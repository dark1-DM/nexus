package dev.nexus.magic;

import dev.nexus.core.ability.AbilityAction;
import dev.nexus.core.ability.AbilityType;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.magic.event.SpellCastEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spells, mana, mastery, books, scrolls, crafting and summons. Casting happens on the main thread; mana is also safe to spend from other
 * threads (the lock lives in {@link PlayerMagic}).
 */
public final class MagicService {

    public enum Result { OK, NOT_LOADED, UNKNOWN, NOT_KNOWN, WORLD, REGION, COOLDOWN, NO_MANA, CANCELLED, FAILED, NO_PERMISSION, SUMMON_CAP }

    public record Cast(Result result, long waitMs, SpellDef spell, double cost) {
    }

    public enum Learn { OK, ALREADY, NOT_LOADED, UNKNOWN, FAILED }

    public enum Craft { OK, UNKNOWN, NO_RECIPE, LOCKED, MISSING, NO_MONEY, NO_SPACE }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MagicStore store;
    private final Map<UUID, PlayerMagic> cache = new ConcurrentHashMap<>();
    private final Map<UUID, List<UUID>> summons = new HashMap<>();
    private final Map<UUID, BukkitTask> summonTasks = new HashMap<>();
    private final NamespacedKey summonKey;
    private final NamespacedKey bookKey;
    private final NamespacedKey scrollKey;
    private volatile MagicCatalog catalog;
    private volatile MagicSettings settings;
    private boolean casting;

    public MagicService(Plugin plugin, NexusAPI nexus, MagicStore store, MagicCatalog catalog, MagicSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.catalog = catalog;
        this.settings = settings;
        this.summonKey = new NamespacedKey(plugin, "summoner");
        this.bookKey = new NamespacedKey(plugin, "book");
        this.scrollKey = new NamespacedKey(plugin, "scroll");
    }

    public MagicCatalog catalog() {
        return catalog;
    }

    public MagicSettings settings() {
        return settings;
    }

    public MagicStore store() {
        return store;
    }

    public void update(MagicCatalog catalog, MagicSettings settings) {
        this.catalog = catalog;
        this.settings = settings;
    }

    public boolean casting() {
        return casting;
    }

    public PlayerMagic data(UUID id) {
        return cache.get(id);
    }

    // ---- load and save ----

    public void load(Player player) {
        UUID id = player.getUniqueId();
        PlayerMagic magic = new PlayerMagic();
        cache.put(id, magic);
        store.load(id).whenComplete((data, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (cache.get(id) != magic) {
                return;
            }
            if (error != null || data == null) {
                plugin.getLogger().warning("Could not load magic data of " + player.getName() + ": " + (error == null ? "no data" : error.getMessage()));
                return;
            }
            for (var e : data.spells.entrySet()) {
                magic.casts.put(e.getKey(), e.getValue()[0]);
            }
            System.arraycopy(data.loadout, 0, magic.loadout, 0, magic.loadout.length);
            magic.selected = Math.max(0, Math.min(settings.loadoutSlots() - 1, data.selected));
            long now = System.currentTimeMillis();
            double max = maxMana(id);
            if (data.mana < 0) {
                magic.set(max, max, now);
            } else {
                double away = Math.max(0, now - data.updatedAt) / 1000.0;
                magic.set(Math.min(max, data.mana + away * settings.regenPerSecond()), max, now);
            }
            magic.loaded = true;
        }));
    }

    public void save(UUID id) {
        PlayerMagic magic = cache.get(id);
        if (magic == null || !magic.loaded) {
            return;
        }
        store.savePlayer(id, magic.mana(maxMana(id), settings.regenPerSecond(), System.currentTimeMillis()), magic.selected);
    }

    public void saveAll() {
        for (UUID id : cache.keySet()) {
            save(id);
        }
    }

    public void unload(Player player) {
        removeSummons(player.getUniqueId());
        cache.remove(player.getUniqueId());
    }

    public void clearAll() {
        for (UUID id : new ArrayList<>(summons.keySet())) {
            removeSummons(id);
        }
        cache.clear();
    }

    // ---- mana ----

    public double maxMana(UUID id) {
        PlayerMagic magic = cache.get(id);
        double max = settings.baseMana();
        if (magic != null) {
            for (String spell : magic.casts.keySet()) {
                max += settings.manaPerMasteryLevel() * (settings.masteryLevel(magic.casts.get(spell)) - 1);
            }
            for (double mod : magic.maxModifiers.values()) {
                max += mod;
            }
        }
        org.bukkit.entity.Player online = plugin.getServer().getPlayer(id);
        if (online != null && !settings.classBonus().isEmpty()) {
            String cls = nexus.placeholders().resolve(online, "classes_id");
            if (cls != null) {
                max += settings.classBonus().getOrDefault(cls.toLowerCase(Locale.ROOT), 0.0);
            }
        }
        return Math.max(1, Math.min(settings.maxManaCap(), max));
    }

    public double mana(UUID id) {
        PlayerMagic magic = cache.get(id);
        return magic == null ? 0 : magic.mana(maxMana(id), settings.regenPerSecond(), System.currentTimeMillis());
    }

    /** Takes mana if it is all there. Safe from any thread. */
    public boolean spendMana(UUID id, double amount) {
        PlayerMagic magic = cache.get(id);
        return magic != null && magic.loaded && magic.spend(amount, maxMana(id), settings.regenPerSecond(), System.currentTimeMillis());
    }

    public void giveMana(UUID id, double amount) {
        PlayerMagic magic = cache.get(id);
        if (magic != null) {
            magic.give(amount, maxMana(id), settings.regenPerSecond(), System.currentTimeMillis());
        }
    }

    public void setMana(UUID id, double value) {
        PlayerMagic magic = cache.get(id);
        if (magic != null) {
            magic.set(value, maxMana(id), System.currentTimeMillis());
        }
    }

    /** Another plugin (a ring, a class) adds to the mana pool under its own key; the pool is still limited by the configured cap. */
    public void setMaxModifier(UUID id, String key, double amount) {
        PlayerMagic magic = cache.get(id);
        if (magic == null) {
            return;
        }
        if (amount == 0) {
            magic.maxModifiers.remove(key);
        } else {
            magic.maxModifiers.put(key, amount);
        }
    }

    // ---- knowledge ----

    public int masteryLevel(UUID id, String spell) {
        PlayerMagic m = cache.get(id);
        return m == null || !m.knows(spell) ? 0 : settings.masteryLevel(m.casts.get(spell));
    }

    public long castsOf(UUID id, String spell) {
        PlayerMagic m = cache.get(id);
        return m == null ? 0 : m.casts.getOrDefault(spell, 0L);
    }

    public Set<String> known(UUID id) {
        PlayerMagic m = cache.get(id);
        return m == null ? Set.of() : new HashSet<>(m.casts.keySet());
    }

    public double costOf(UUID id, SpellDef spell) {
        int level = Math.max(1, masteryLevel(id, spell.id()));
        double cut = Math.min(0.5, settings.costReductionPerMastery() * (level - 1));
        return Math.round(spell.mana() * (1 - cut) * 10.0) / 10.0;
    }

    public double powerOf(UUID id, SpellDef spell) {
        return 1 + settings.powerPerMastery() * (Math.max(1, masteryLevel(id, spell.id())) - 1);
    }

    /**
     * Learns a spell once. The database row decides: a second try, even from another server at the same moment, comes back false.
     * The callback runs on the main thread.
     */
    public void learn(Player player, String spellId, java.util.function.Consumer<Learn> done) {
        UUID id = player.getUniqueId();
        PlayerMagic m = cache.get(id);
        SpellDef spell = catalog.get(spellId);
        if (spell == null) {
            done.accept(Learn.UNKNOWN);
            return;
        }
        if (m == null || !m.loaded) {
            done.accept(Learn.NOT_LOADED);
            return;
        }
        if (m.knows(spell.id()) || !m.learning.add(spell.id())) {
            done.accept(Learn.ALREADY);
            return;
        }
        store.learn(id, spell.id()).whenComplete((created, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            m.learning.remove(spell.id());
            if (error != null) {
                plugin.getLogger().warning("Could not save a learned spell: " + error.getMessage());
                done.accept(Learn.FAILED);
            } else if (!created) {
                m.casts.putIfAbsent(spell.id(), 0L);
                done.accept(Learn.ALREADY);
            } else {
                m.casts.put(spell.id(), 0L);
                done.accept(Learn.OK);
            }
        }));
    }

    public void forget(UUID id, String spell) {
        PlayerMagic m = cache.get(id);
        if (m != null) {
            m.casts.remove(spell);
            for (int i = 0; i < m.loadout.length; i++) {
                if (spell.equals(m.loadout[i])) {
                    m.loadout[i] = null;
                }
            }
            store.saveLoadout(id, m.loadout);
        }
        store.unlearn(id, spell);
    }

    // ---- loadout ----

    public String inSlot(UUID id, int slot) {
        PlayerMagic m = cache.get(id);
        return m == null || slot < 0 || slot >= settings.loadoutSlots() ? null : m.loadout[slot];
    }

    public int selected(UUID id) {
        PlayerMagic m = cache.get(id);
        return m == null ? 0 : m.selected;
    }

    public boolean bind(Player player, int slot, String spellId) {
        PlayerMagic m = cache.get(player.getUniqueId());
        SpellDef spell = catalog.get(spellId);
        if (m == null || spell == null || !m.knows(spell.id()) || slot < 0 || slot >= settings.loadoutSlots()) {
            return false;
        }
        m.loadout[slot] = spell.id();
        store.saveLoadout(player.getUniqueId(), m.loadout);
        return true;
    }

    public void select(Player player, int slot) {
        PlayerMagic m = cache.get(player.getUniqueId());
        if (m != null && slot >= 0 && slot < settings.loadoutSlots()) {
            m.selected = slot;
            save(player.getUniqueId());
        }
    }

    // ---- casting ----

    public Cast cast(Player player, String spellId) {
        return cast(player, catalog.get(spellId), false);
    }

    public Cast castSelected(Player player) {
        String id = inSlot(player.getUniqueId(), selected(player.getUniqueId()));
        return id == null ? new Cast(Result.UNKNOWN, 0, null, 0) : cast(player, catalog.get(id), false);
    }

    public Cast cast(Player player, SpellDef spell, boolean scroll) {
        UUID id = player.getUniqueId();
        PlayerMagic m = cache.get(id);
        if (spell == null) {
            return new Cast(Result.UNKNOWN, 0, null, 0);
        }
        if (casting || m == null || !m.loaded) {
            return new Cast(Result.NOT_LOADED, 0, spell, 0);
        }
        if (!scroll && !m.knows(spell.id())) {
            return new Cast(Result.NOT_KNOWN, 0, spell, 0);
        }
        String school = "nexusmagic.school." + spell.school();
        // a school is allowed unless a permission plugin sets that node (or the wildcard) to false explicitly
        if (!player.hasPermission("nexusmagic.use") || (player.isPermissionSet(school) && !player.hasPermission(school))) {
            return new Cast(Result.NO_PERMISSION, 0, spell, 0);
        }
        if (settings.disabledWorlds().contains(player.getWorld().getName())) {
            return new Cast(Result.WORLD, 0, spell, 0);
        }
        if (nexus.regions().denies(player.getLocation(), "magic-cast", player)) {
            return new Cast(Result.REGION, 0, spell, 0);
        }
        String key = "nexusmagic:" + spell.id();
        long wait = nexus.cooldowns().remaining(id, key);
        if (wait > 0) {
            return new Cast(Result.COOLDOWN, wait, spell, 0);
        }
        double cost = scroll ? 0 : costOf(id, spell);
        if (cost > 0 && mana(id) + 1e-9 < cost) {
            return new Cast(Result.NO_MANA, 0, spell, cost);
        }
        SpellCastEvent event = new SpellCastEvent(player, spell, scroll);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return new Cast(Result.CANCELLED, 0, spell, cost);
        }
        double power = scroll ? 1 : powerOf(id, spell);
        boolean ok;
        casting = true;
        try {
            ok = run(player, spell, power);
        } finally {
            casting = false;
        }
        if (!ok) {
            return new Cast(spell.type() == SpellType.SUMMON ? Result.SUMMON_CAP : Result.FAILED, 0, spell, cost);
        }
        if (cost > 0 && !spendMana(id, cost)) {
            // mana dropped between the check and the effect (another thread spent it); the spell already ran, so no refund is possible,
            // but the pool is never overdrawn: it just stays at zero.
            m.set(0, maxMana(id), System.currentTimeMillis());
        }
        if (spell.cooldownSeconds() > 0 && !player.hasPermission("nexusmagic.bypass.cooldown")) {
            nexus.cooldowns().setPersistent(id, key, spell.cooldownSeconds() * 1000L);
        }
        if (!scroll) {
            long casts = m.casts.merge(spell.id(), 1L, Long::sum);
            store.saveCasts(id, spell.id(), casts);
        }
        try {
            CustomProgress.fire(player, "nexusmagic:cast", 1, player.getLocation());
            CustomProgress.fire(player, "nexusmagic:" + spell.school(), 1, player.getLocation());
        } catch (IllegalArgumentException ignored) {
            // a school name with odd characters is simply not reported
        }
        return new Cast(Result.OK, 0, spell, cost);
    }

    private boolean run(Player player, SpellDef spell, double power) {
        return switch (spell.type()) {
            case PROJECTILE -> bolt(player, spell, power);
            case SUMMON -> summon(player, spell);
            default -> scaled(spell.action(), power).run(player, null);
        };
    }

    private AbilityAction scaled(AbilityAction base, double power) {
        Map<String, Object> params = new HashMap<>(base.params());
        if (params.get("damage") instanceof Double dmg) {
            params.put("damage", Math.min(settings.damageCap(), dmg * power));
        }
        if (base.type() == AbilityType.HEAL && params.get("amount") instanceof Double amount) {
            params.put("amount", Math.min(settings.damageCap(), amount * power));
        }
        return new AbilityAction(base.type(), Map.copyOf(params));
    }

    private boolean bolt(Player player, SpellDef spell, double power) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        RayTraceResult hit = player.getWorld().rayTrace(eye, dir, spell.range(), org.bukkit.FluidCollisionMode.NEVER, true, 0.3,
                e -> e instanceof LivingEntity && !e.equals(player) && !(e instanceof org.bukkit.entity.ArmorStand) && !e.isDead());
        double length = hit == null ? spell.range() : hit.getHitPosition().distance(eye.toVector());
        int steps = (int) Math.min(settings.particlesPerCast(), Math.max(1, length * 2));
        for (int i = 1; i <= steps; i++) {
            Location at = eye.clone().add(dir.clone().multiply(length * i / steps));
            player.getWorld().spawnParticle(spell.particle(), at, 1, 0, 0, 0, 0);
        }
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.6f, 1.4f);
        if (hit != null && hit.getHitEntity() instanceof LivingEntity target && spell.damage() > 0) {
            double amount = Math.min(settings.damageCap(), spell.damage() * power);
            target.damage(amount, player);
            if (spell.fireTicks() > 0) {
                target.setFireTicks(Math.min(200, spell.fireTicks()));
            }
        }
        return true;
    }

    // ---- summons ----

    private boolean summon(Player player, SpellDef spell) {
        UUID owner = player.getUniqueId();
        List<UUID> mine = summons.computeIfAbsent(owner, k -> new ArrayList<>());
        mine.removeIf(u -> {
            Entity e = plugin.getServer().getEntity(u);
            return e == null || e.isDead();
        });
        int total = summons.values().stream().mapToInt(List::size).sum();
        if (mine.size() + spell.summonCount() > settings.summonsPerPlayer() || total + spell.summonCount() > settings.summonsTotal()) {
            return false;
        }
        for (int i = 0; i < spell.summonCount(); i++) {
            Location at = player.getLocation().add(Math.cos(i * 2.1) * 1.5, 0, Math.sin(i * 2.1) * 1.5);
            Entity e = player.getWorld().spawnEntity(at, spell.summon());
            e.setPersistent(false);
            e.getPersistentDataContainer().set(summonKey, PersistentDataType.STRING, owner.toString());
            if (e instanceof Mob mob) {
                mob.setRemoveWhenFarAway(true);
                mob.setCanPickupItems(false);
            }
            if (e instanceof Tameable t) {
                t.setOwner(player);
            }
            if (e instanceof IronGolem g) {
                g.setPlayerCreated(true);
            }
            mine.add(e.getUniqueId());
        }
        BukkitTask old = summonTasks.remove(owner);
        if (old != null) {
            old.cancel();
        }
        summonTasks.put(owner, plugin.getServer().getScheduler().runTaskLater(plugin, () -> removeSummons(owner), spell.summonSeconds() * 20L));
        return true;
    }

    public boolean isSummon(Entity e) {
        return e.getPersistentDataContainer().has(summonKey, PersistentDataType.STRING);
    }

    public int summonCount(UUID owner) {
        List<UUID> l = summons.get(owner);
        return l == null ? 0 : l.size();
    }

    public void removeSummons(UUID owner) {
        BukkitTask t = summonTasks.remove(owner);
        if (t != null) {
            t.cancel();
        }
        List<UUID> list = summons.remove(owner);
        if (list == null) {
            return;
        }
        for (UUID u : list) {
            Entity e = plugin.getServer().getEntity(u);
            if (e != null) {
                e.remove();
            }
        }
    }

    // ---- books, scrolls ----

    public ItemStack book(SpellDef spell) {
        return tagged(spell, bookKey, "<#4F8CFF>Spellbook: ", "book-lore", Material.ENCHANTED_BOOK);
    }

    public ItemStack scroll(SpellDef spell) {
        return tagged(spell, scrollKey, "<#FFB84D>Scroll: ", "scroll-lore", Material.PAPER);
    }

    private ItemStack tagged(SpellDef spell, NamespacedKey key, String prefix, String loreKey, Material type) {
        ItemStack stack = dev.nexus.core.item.ItemBuilder.of(type).name(prefix + spell.name(), dev.nexus.core.message.Placeholders.create())
                .lore(List.of("<gray>" + spell.description(), "<dark_gray>" + spell.school() + ", mana " + spell.mana()), dev.nexus.core.message.Placeholders.create()).glow(true).build();
        var meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, spell.id());
        stack.setItemMeta(meta);
        return stack;
    }

    public String bookSpell(ItemStack stack) {
        return read(stack, bookKey);
    }

    public String scrollSpell(ItemStack stack) {
        return read(stack, scrollKey);
    }

    private String read(ItemStack stack, NamespacedKey key) {
        if (stack == null || !stack.hasItemMeta()) {
            return null;
        }
        return stack.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    /** Hands an item back; whatever does not fit lands at the player's feet. */
    public void giveBack(Player player, ItemStack stack) {
        for (ItemStack left : player.getInventory().addItem(stack).values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), left);
        }
    }

    // ---- crafting ----

    public boolean visible(UUID id, SpellDef spell) {
        if (spell.recipe() == null) {
            return false;
        }
        PlayerMagic m = cache.get(id);
        return m != null && m.casts.keySet().containsAll(spell.recipe().requires());
    }

    public Craft craft(Player player, String spellId) {
        SpellDef spell = catalog.get(spellId);
        if (spell == null) {
            return Craft.UNKNOWN;
        }
        SpellDef.Recipe r = spell.recipe();
        if (r == null) {
            return Craft.NO_RECIPE;
        }
        if (!visible(player.getUniqueId(), spell)) {
            return Craft.LOCKED;
        }
        for (var e : r.components().entrySet()) {
            if (!player.getInventory().containsAtLeast(new ItemStack(e.getKey()), e.getValue())) {
                return Craft.MISSING;
            }
        }
        if (r.cost() > 0 && !nexus.economy().has(player, r.cost())) {
            return Craft.NO_MONEY;
        }
        ItemStack result = book(spell);
        if (player.getInventory().firstEmpty() == -1) {
            return Craft.NO_SPACE;
        }
        if (r.cost() > 0 && !nexus.economy().withdraw(player, r.cost()).success()) {
            return Craft.NO_MONEY;
        }
        for (var e : r.components().entrySet()) {
            player.getInventory().removeItem(new ItemStack(e.getKey(), e.getValue()));
        }
        player.getInventory().addItem(result);
        return Craft.OK;
    }

    public Collection<SpellDef> spellsOf(UUID id) {
        List<SpellDef> out = new ArrayList<>();
        for (SpellDef s : catalog.all()) {
            if (known(id).contains(s.id())) {
                out.add(s);
            }
        }
        return out;
    }
}
