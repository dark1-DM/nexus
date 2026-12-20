package dev.nexus.pets;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fox;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Player;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Pets are rows in the database first and entities only while they are out. One pet per owner is out at a time. The entity is a
 * normal mob with its goals removed: this class walks it to the owner and, in defend mode, hits hostile mobs near the owner. It
 * never targets players, takes no damage from players or the environment, and when hostile mobs would kill it it is sent home
 * to recover instead.
 */
@SuppressWarnings({"deprecation", "removal"})
public final class PetService {

    public enum Result { OK, NOT_LOADED, NOT_YOURS, DOWNED, COMBAT, REGION, CAP, WORLD, ERROR }

    public enum GiveResult { OK, STABLE_FULL, UNKNOWN_SPECIES, NOT_LOADED }

    public enum Mode { FOLLOW, DEFEND, PASSIVE;
        public Mode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Mode of(String s) {
            for (Mode m : values()) {
                if (m.name().equalsIgnoreCase(s)) {
                    return m;
                }
            }
            return FOLLOW;
        }
    }

    /** What is cached for a player while they are online. */
    public static final class Account {
        public boolean loaded() {
            return loaded;
        }

        public long activeId() {
            return activeId;
        }

        final List<PetData> pets = new ArrayList<>();
        long activeId;
        Mode mode = Mode.FOLLOW;
        int extraSlots;
        boolean loaded;
        boolean wantOut;
        final Map<Long, Long> abilityReady = new HashMap<>();
        double xpBuffer;
        long xpWindowStart;
        double xpWindow;
    }

    public static final class Out {
        final PetData pet;
        final Mob entity;
        final UUID owner;
        long nextAttack;
        long lastDamaged;
        long happinessTick;
        UUID target;

        Out(PetData pet, Mob entity, UUID owner) {
            this.pet = pet;
            this.entity = entity;
            this.owner = owner;
        }
    }

    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N} '_-]+");

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final PetStore store;
    private volatile PetCatalog catalog;
    private volatile PetSettings settings;
    private final MessageBundle messages;
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, Out> out = new ConcurrentHashMap<>();
    private final NamespacedKey petKey;
    private final NamespacedKey eggKey;
    private PetHooks hooks = new PetHooks(null);
    private long summoned;
    private long downs;

    public PetService(Plugin plugin, NexusAPI nexus, PetStore store, PetCatalog catalog, PetSettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.catalog = catalog;
        this.settings = settings;
        this.messages = messages;
        this.petKey = new NamespacedKey(plugin, "pet");
        this.eggKey = new NamespacedKey(plugin, "egg");
    }

    public void update(PetCatalog catalog, PetSettings settings) {
        this.catalog = catalog;
        this.settings = settings;
    }

    public void hooks(PetHooks hooks) {
        this.hooks = hooks;
    }

    public PetCatalog catalog() {
        return catalog;
    }

    public PetSettings settings() {
        return settings;
    }

    public NamespacedKey petKey() {
        return petKey;
    }

    public NamespacedKey eggKey() {
        return eggKey;
    }

    public long summoned() {
        return summoned;
    }

    public long downs() {
        return downs;
    }

    public int outCount() {
        return out.size();
    }

    // ------------------------------------------------------------------ accounts

    public CompletableFuture<Void> load(Player player) {
        UUID id = player.getUniqueId();
        Account a = accounts.computeIfAbsent(id, k -> new Account());
        return store.load(id).thenAccept(l -> Bukkit.getScheduler().runTask(plugin, () -> {
            a.pets.clear();
            a.pets.addAll(l.pets);
            a.activeId = l.activeId;
            a.mode = Mode.of(l.mode);
            a.extraSlots = l.extraSlots;
            a.loaded = true;
            if (settings.resummonOnJoin() && a.activeId > 0 && player.isOnline()) {
                pet(id, a.activeId).ifPresent(p -> summon(player, p));
            }
        }));
    }

    /** Takes a player's pet back in and writes what changed. */
    public void unload(UUID id, boolean persistActive) {
        dismiss(id, false);
        Account a = accounts.remove(id);
        if (a != null) {
            for (PetData p : a.pets) {
                if (p.dirty) {
                    p.dirty = false;
                    store.save(p);
                }
            }
        }
    }

    public Account account(UUID id) {
        return accounts.get(id);
    }

    public boolean loaded(UUID id) {
        Account a = accounts.get(id);
        return a != null && a.loaded;
    }

    public List<PetData> owned(UUID id) {
        Account a = accounts.get(id);
        return a == null ? List.of() : List.copyOf(a.pets);
    }

    public Optional<PetData> pet(UUID owner, long petId) {
        Account a = accounts.get(owner);
        if (a == null) {
            return Optional.empty();
        }
        return a.pets.stream().filter(p -> p.id == petId).findFirst();
    }

    public Optional<PetData> active(UUID owner) {
        Out o = out.get(owner);
        return o == null ? Optional.empty() : Optional.of(o.pet);
    }

    public Optional<Mob> entityOf(UUID owner) {
        Out o = out.get(owner);
        return o == null ? Optional.empty() : Optional.of(o.entity);
    }

    public Mode mode(UUID owner) {
        Account a = accounts.get(owner);
        return a == null ? Mode.FOLLOW : a.mode;
    }

    /** The owner of a pet entity, or null when the entity is not a live pet of this plugin run. */
    public UUID ownerOf(Entity e) {
        String s = e.getPersistentDataContainer().get(petKey, PersistentDataType.STRING);
        if (s == null) {
            return null;
        }
        try {
            UUID owner = UUID.fromString(s.split(":")[0]);
            Out o = out.get(owner);
            return o != null && o.entity.getUniqueId().equals(e.getUniqueId()) ? owner : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public boolean isPetEntity(Entity e) {
        return e.getPersistentDataContainer().has(petKey, PersistentDataType.STRING);
    }

    public Out outOf(UUID owner) {
        return out.get(owner);
    }

    // ------------------------------------------------------------------ limits

    public int stableLimit(Player p) {
        Account a = accounts.get(p.getUniqueId());
        int limit = settings.baseStable() + (a == null ? 0 : a.extraSlots);
        int best = 0;
        for (var perm : p.getEffectivePermissions()) {
            String n = perm.getPermission();
            if (perm.getValue() && n.startsWith("nexuspets.limit.")) {
                try {
                    best = Math.max(best, Integer.parseInt(n.substring(16)));
                } catch (NumberFormatException ignored) {
                    // not a number: not a limit node
                }
            }
        }
        return Math.max(limit, best);
    }

    public int extraSlots(UUID id) {
        Account a = accounts.get(id);
        return a == null ? 0 : a.extraSlots;
    }

    // ------------------------------------------------------------------ giving and releasing

    public CompletableFuture<GiveResult> give(Player player, String speciesId, int level) {
        PetSpecies sp = catalog.get(speciesId);
        Account a = accounts.get(player.getUniqueId());
        if (sp == null) {
            return CompletableFuture.completedFuture(GiveResult.UNKNOWN_SPECIES);
        }
        if (a == null || !a.loaded) {
            return CompletableFuture.completedFuture(GiveResult.NOT_LOADED);
        }
        if (a.pets.size() >= stableLimit(player)) {
            return CompletableFuture.completedFuture(GiveResult.STABLE_FULL);
        }
        int lvl = Math.max(1, Math.min(settings.maxLevel(), level));
        PetData pet = new PetData(0, player.getUniqueId(), sp.id(), sp.name().replaceAll("<[^>]*>", ""), lvl, 0, settings.startHappiness(), sp.defaultSkin(),
                System.currentTimeMillis(), 0, 0);
        PetData placeholder = pet;
        a.pets.add(placeholder); // counts against the limit while the insert is running
        return store.insert(pet).handle((id, err) -> {
            if (err != null || id == null || id <= 0) {
                Bukkit.getScheduler().runTask(plugin, () -> a.pets.remove(placeholder));
                return GiveResult.NOT_LOADED;
            }
            PetData saved = new PetData(id, pet.owner, pet.species, pet.name, pet.level, pet.xp, pet.happiness, pet.skin, pet.createdAt, 0, 0);
            Bukkit.getScheduler().runTask(plugin, () -> {
                a.pets.remove(placeholder);
                a.pets.add(saved);
            });
            return GiveResult.OK;
        });
    }

    public CompletableFuture<Boolean> release(Player player, long petId) {
        Account a = accounts.get(player.getUniqueId());
        Optional<PetData> pet = pet(player.getUniqueId(), petId);
        if (a == null || pet.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        Out o = out.get(player.getUniqueId());
        if (o != null && o.pet.id == petId) {
            dismiss(player.getUniqueId(), true);
        }
        a.pets.remove(pet.get());
        return store.delete(player.getUniqueId(), petId).thenApply(v -> true);
    }

    // ------------------------------------------------------------------ summoning

    public Result summon(Player player, PetData pet) {
        Account a = accounts.get(player.getUniqueId());
        if (a == null || !a.loaded) {
            return Result.NOT_LOADED;
        }
        if (!a.pets.contains(pet)) {
            return Result.NOT_YOURS;
        }
        PetSpecies sp = catalog.get(pet.species);
        if (sp == null) {
            return Result.ERROR;
        }
        long now = System.currentTimeMillis();
        if (pet.downedUntil > now) {
            return Result.DOWNED;
        }
        if (settings.disabledWorlds().contains(player.getWorld().getName())) {
            return Result.WORLD;
        }
        if (settings.blockInCombat() && hooks.tagged(player.getUniqueId())) {
            return Result.COMBAT;
        }
        if (nexus.regions().denies(player.getLocation(), "pets-summon", player)) {
            return Result.REGION;
        }
        Out current = out.get(player.getUniqueId());
        if (current == null && out.size() >= settings.activeCap()) {
            return Result.CAP;
        }
        dismiss(player.getUniqueId(), false);
        Mob mob = spawn(player, pet, sp);
        if (mob == null) {
            return Result.ERROR;
        }
        Out o = new Out(pet, mob, player.getUniqueId());
        o.happinessTick = now;
        out.put(player.getUniqueId(), o);
        a.activeId = pet.id;
        summoned++;
        store.saveActive(player.getUniqueId(), pet.id, a.mode.key());
        applyPassives(player, o, sp);
        return Result.OK;
    }

    /** Takes the pet in. With {@code forget} the owner has no pet out any more (it will not come back on the next join). */
    public void dismiss(UUID owner, boolean forget) {
        Out o = out.remove(owner);
        Account a = accounts.get(owner);
        if (o != null) {
            o.entity.remove();
            Player p = Bukkit.getPlayer(owner);
            if (p != null) {
                clearPassives(p);
            }
            if (o.pet.dirty) {
                o.pet.dirty = false;
                store.save(o.pet);
            }
        }
        if (forget && a != null && a.activeId != 0) {
            a.activeId = 0;
            store.saveActive(owner, 0, "follow");
        }
    }

    private Mob spawn(Player owner, PetData pet, PetSpecies sp) {
        Location at = behind(owner);
        Class<? extends Entity> cls = sp.entity().getEntityClass();
        if (cls == null || at.getWorld() == null) {
            return null;
        }
        Entity spawned = at.getWorld().spawn(at, cls, e -> {
            e.getPersistentDataContainer().set(petKey, PersistentDataType.STRING, owner.getUniqueId() + ":" + pet.id);
            e.setPersistent(false);
            e.setSilent(false);
            e.setInvulnerable(false);
            e.customName(displayName(pet, sp));
            e.setCustomNameVisible(true);
            if (e instanceof Mob m) {
                optional(() -> m.setRemoveWhenFarAway(false));
                optional(() -> m.setCanPickupItems(false));
                m.setTarget(null);
            }
            if (e instanceof Ageable ag) {
                if (sp.baby()) {
                    ag.setBaby();
                } else {
                    ag.setAdult();
                }
                optional(() -> ag.setAgeLock(true));
            }
            if (e instanceof Tameable t) {
                t.setTamed(false);
            }
            skin(e, sp.skins().get(pet.skin));
        });
        if (!(spawned instanceof Mob mob)) {
            spawned.remove();
            return null;
        }
        optional(() -> plugin.getServer().getMobGoals().removeAllGoals(mob));
        applyStats(mob, pet, sp);
        return mob;
    }

    private void applyStats(Mob mob, PetData pet, PetSpecies sp) {
        AttributeInstance hp = mob.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(Math.max(1, sp.healthAt(pet.level)));
            mob.setHealth(hp.getValue());
        }
        AttributeInstance speed = mob.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            speed.setBaseValue(Math.max(0.1, speed.getBaseValue() * Math.min(2.0, sp.speed())));
        }
    }

    public Component displayName(PetData pet, PetSpecies sp) {
        String hex = settings.rarityColors().getOrDefault(sp.rarity(), "#AAAAAA");
        TextColor color = TextColor.fromHexString(hex);
        return Component.text(pet.name, color == null ? NamedTextColor.GRAY : color).append(Component.text(" [" + pet.level + "]", NamedTextColor.DARK_GRAY));
    }

    private void skin(Entity e, String variant) {
        if (variant == null || variant.isEmpty()) {
            return;
        }
        try {
            if (e instanceof Fox f) {
                f.setFoxType(Fox.Type.valueOf(variant));
            } else if (e instanceof Rabbit r) {
                r.setRabbitType(Rabbit.Type.valueOf(variant));
            } else if (e instanceof Parrot p) {
                p.setVariant(Parrot.Variant.valueOf(variant));
            } else if (e instanceof Axolotl x) {
                x.setVariant(Axolotl.Variant.valueOf(variant));
            }
        } catch (IllegalArgumentException ignored) {
            // an unknown variant keeps the mob's default look
        }
    }

    private static void optional(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException ignored) {
            // not every mob supports every setting
        }
    }

    private static Location behind(Player owner) {
        Location loc = owner.getLocation();
        org.bukkit.util.Vector back = loc.getDirection().setY(0);
        if (back.lengthSquared() < 1e-4) {
            back = new org.bukkit.util.Vector(0, 0, 1);
        }
        back.normalize().multiply(-1.5);
        Location at = loc.clone().add(back);
        at.setPitch(0);
        return at;
    }

    // ------------------------------------------------------------------ names, mode, skin

    public boolean validName(String name) {
        if (name == null) {
            return false;
        }
        String n = name.trim();
        if (n.length() < settings.nameMin() || n.length() > settings.nameMax() || !NAME.matcher(n).matches()) {
            return false;
        }
        String low = n.toLowerCase(Locale.ROOT);
        for (String bad : settings.blockedNames()) {
            if (!bad.isBlank() && low.contains(bad)) {
                return false;
            }
        }
        return true;
    }

    public boolean rename(Player player, PetData pet, String name) {
        if (!validName(name) || !pet(player.getUniqueId(), pet.id).isPresent()) {
            return false;
        }
        pet.name = name.trim();
        pet.touch();
        Out o = out.get(player.getUniqueId());
        PetSpecies sp = catalog.get(pet.species);
        if (o != null && o.pet == pet && sp != null) {
            o.entity.customName(displayName(pet, sp));
        }
        store.save(pet);
        pet.dirty = false;
        return true;
    }

    public void setMode(Player player, Mode mode) {
        Account a = accounts.get(player.getUniqueId());
        if (a == null) {
            return;
        }
        a.mode = mode;
        Out o = out.get(player.getUniqueId());
        if (o != null) {
            o.target = null;
            store.saveActive(player.getUniqueId(), o.pet.id, mode.key());
        }
    }

    /** Cycles through the species' skins the player may use. */
    public boolean nextSkin(Player player, PetData pet) {
        PetSpecies sp = catalog.get(pet.species);
        if (sp == null || sp.skins().size() < 2) {
            return false;
        }
        List<String> usable = new ArrayList<>();
        for (String id : sp.skins().keySet()) {
            if (id.equals(pet.skin) || player.hasPermission("nexuspets.skin." + id) || player.hasPermission("nexuspets.skin.*") || id.equals(sp.defaultSkin())) {
                usable.add(id);
            }
        }
        if (usable.size() < 2) {
            return false;
        }
        int i = usable.indexOf(pet.skin);
        pet.skin = usable.get((i + 1) % usable.size());
        pet.touch();
        Out o = out.get(player.getUniqueId());
        if (o != null && o.pet == pet) {
            skin(o.entity, sp.skins().get(pet.skin));
        }
        store.save(pet);
        pet.dirty = false;
        return true;
    }

    // ------------------------------------------------------------------ experience, feeding, evolving

    public void addXp(Player player, PetData pet, double amount, boolean fromActivity) {
        Account a = accounts.get(player.getUniqueId());
        if (a == null || amount <= 0 || pet.level >= settings.maxLevel()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (fromActivity) {
            if (now - a.xpWindowStart > 60_000) {
                a.xpWindowStart = now;
                a.xpWindow = 0;
            }
            if (a.xpWindow + amount > settings.xpPerMinuteCap()) {
                return;
            }
            a.xpWindow += amount;
        }
        a.xpBuffer += amount;
        long whole = (long) a.xpBuffer;
        if (whole < 1) {
            return;
        }
        a.xpBuffer -= whole;
        pet.xp += whole;
        boolean leveled = false;
        while (pet.level < settings.maxLevel() && pet.xp >= settings.xpFor(pet.level)) {
            pet.xp -= settings.xpFor(pet.level);
            pet.level++;
            leveled = true;
        }
        pet.touch();
        if (leveled) {
            levelUp(player, pet);
        }
    }

    private void levelUp(Player player, PetData pet) {
        PetSpecies sp = catalog.get(pet.species);
        Out o = out.get(player.getUniqueId());
        if (o != null && o.pet == pet && sp != null) {
            applyStats(o.entity, pet, sp);
            o.entity.customName(displayName(pet, sp));
            applyPassives(player, o, sp);
            o.entity.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, o.entity.getLocation().add(0, 0.8, 0), 12, 0.4, 0.4, 0.4, 0);
        }
        messages.send(player, "levelup", Placeholders.create().add("name", pet.name).add("level", pet.level));
        nexus.sounds().play(player, "success");
        store.save(pet);
        pet.dirty = false;
    }

    /** Result of feeding: how long to wait, or 0 when it worked. -1 means the item is not food for this pet. */
    public long feed(Player player, PetData pet, ItemStack food) {
        PetSpecies sp = catalog.get(pet.species);
        if (sp == null || food == null || !sp.foods().contains(food.getType())) {
            return -1;
        }
        long now = System.currentTimeMillis();
        long wait = pet.lastFed + settings.feedCooldownSeconds() * 1000L - now;
        if (wait > 0) {
            return wait;
        }
        food.setAmount(food.getAmount() - 1);
        pet.lastFed = now;
        pet.happiness = Math.min(100, pet.happiness + settings.feedHappiness());
        pet.touch();
        addXp(player, pet, settings.feedXp(), false);
        Out o = out.get(player.getUniqueId());
        if (o != null && o.pet == pet) {
            o.entity.getWorld().spawnParticle(Particle.HEART, o.entity.getLocation().add(0, 0.8, 0), 4, 0.3, 0.3, 0.3, 0);
        }
        return 0;
    }

    public boolean canEvolve(PetData pet) {
        PetSpecies sp = catalog.get(pet.species);
        return sp != null && sp.evolution() != null && catalog.get(sp.evolution().into()) != null && pet.level >= sp.evolution().level();
    }

    public enum EvolveResult { OK, NOT_READY, NO_MONEY, ERROR }

    public EvolveResult evolve(Player player, PetData pet) {
        PetSpecies sp = catalog.get(pet.species);
        if (!canEvolve(pet)) {
            return EvolveResult.NOT_READY;
        }
        double cost = sp.evolution().cost();
        if (cost > 0) {
            if (!nexus.economy().isAvailable() || !nexus.economy().has(player, cost) || !nexus.economy().withdraw(player, cost).success()) {
                return EvolveResult.NO_MONEY;
            }
        }
        String oldSpecies = pet.species;
        pet.species = sp.evolution().into();
        PetSpecies next = catalog.get(pet.species);
        if (pet.name.equals(sp.name().replaceAll("<[^>]*>", ""))) {
            pet.name = next.name().replaceAll("<[^>]*>", "");
        }
        pet.skin = next.defaultSkin();
        pet.touch();
        store.save(pet).whenComplete((v, err) -> {
            if (err != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    pet.species = oldSpecies;
                    if (cost > 0) {
                        nexus.economy().deposit(player, cost);
                    }
                });
            }
        });
        pet.dirty = false;
        Out o = out.get(player.getUniqueId());
        if (o != null && o.pet == pet) {
            summon(player, pet);
        }
        return EvolveResult.OK;
    }

    public CompletableFuture<Boolean> buySlot(Player player) {
        Account a = accounts.get(player.getUniqueId());
        if (a == null || a.extraSlots >= settings.maxExtraSlots() || !nexus.economy().isAvailable()) {
            return CompletableFuture.completedFuture(false);
        }
        double cost = settings.slotCost() * (a.extraSlots + 1);
        if (cost > 0 && !nexus.economy().withdraw(player, cost).success()) {
            return CompletableFuture.completedFuture(false);
        }
        a.extraSlots++;
        return store.saveSlots(player.getUniqueId(), a.extraSlots).handle((v, err) -> {
            if (err != null) {
                a.extraSlots--;
                if (cost > 0) {
                    nexus.economy().deposit(player, cost);
                }
                return false;
            }
            return true;
        });
    }

    public double slotCost(UUID id) {
        return settings.slotCost() * (extraSlots(id) + 1);
    }

    // ------------------------------------------------------------------ abilities and passives

    public enum AbilityResult { OK, NONE, LEVEL, COOLDOWN, SULKING, NO_PET }

    public long cooldownLeft(UUID owner, PetData pet) {
        Account a = accounts.get(owner);
        Long ready = a == null ? null : a.abilityReady.get(pet.id);
        return ready == null ? 0 : Math.max(0, ready - System.currentTimeMillis());
    }

    public boolean sulking(PetData pet) {
        return pet.happiness < settings.sulkBelow();
    }

    public AbilityResult useAbility(Player player) {
        Out o = out.get(player.getUniqueId());
        if (o == null) {
            return AbilityResult.NO_PET;
        }
        PetSpecies sp = catalog.get(o.pet.species);
        if (sp == null || sp.ability() == null) {
            return AbilityResult.NONE;
        }
        PetSpecies.Ability ab = sp.ability();
        if (o.pet.level < ab.minLevel()) {
            return AbilityResult.LEVEL;
        }
        if (sulking(o.pet)) {
            return AbilityResult.SULKING;
        }
        if (cooldownLeft(player.getUniqueId(), o.pet) > 0) {
            return AbilityResult.COOLDOWN;
        }
        double amount = ab.amount() + ab.perLevel() * (o.pet.level - 1);
        switch (ab.type()) {
            case "heal" -> {
                var max = player.getAttribute(Attribute.MAX_HEALTH);
                player.setHealth(Math.min(max == null ? 20 : max.getValue(), player.getHealth() + amount));
                player.getWorld().spawnParticle(Particle.HEART, player.getLocation().add(0, 1.6, 0), 6, 0.4, 0.3, 0.4, 0);
            }
            case "shield" -> {
                player.setAbsorptionAmount(Math.min(20, player.getAbsorptionAmount() + amount));
                player.getWorld().spawnParticle(Particle.ENCHANT, player.getLocation().add(0, 1, 0), 20, 0.5, 0.6, 0.5, 0.2);
            }
            case "strike" -> {
                LivingEntity target = nearestEnemy(o.entity.getLocation(), 8);
                if (target != null) {
                    target.damage(amount, o.entity);
                    target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 12, 0.3, 0.4, 0.3, 0.1);
                } else {
                    return AbilityResult.NONE;
                }
            }
            case "boost" -> {
                for (String spec : ab.effects()) {
                    String[] p = spec.split(":");
                    PotionEffectType t = p.length > 0 ? Registry.EFFECT.get(NamespacedKey.minecraft(p[0].toLowerCase(Locale.ROOT))) : null;
                    if (t != null) {
                        int seconds = p.length > 1 ? parse(p[1], 10) : 10;
                        int amp = p.length > 2 ? parse(p[2], 0) : 0;
                        player.addPotionEffect(new PotionEffect(t, seconds * 20, amp, true, true, true));
                    }
                }
                player.getWorld().spawnParticle(Particle.FIREWORK, player.getLocation().add(0, 1, 0), 10, 0.4, 0.4, 0.4, 0.05);
            }
            default -> {
                return AbilityResult.NONE;
            }
        }
        accounts.get(player.getUniqueId()).abilityReady.put(o.pet.id, System.currentTimeMillis() + ab.cooldownSeconds() * 1000L);
        return AbilityResult.OK;
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void applyPassives(Player player, Out o, PetSpecies sp) {
        clearPassives(player);
        if (sulking(o.pet)) {
            return;
        }
        for (PetSpecies.Passive p : sp.passives()) {
            if (o.pet.level < p.minLevel() || !"attribute".equals(p.type())) {
                continue;
            }
            Attribute attr = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(p.attribute()));
            AttributeInstance inst = attr == null ? null : player.getAttribute(attr);
            if (inst != null) {
                double amount = p.amount() + p.perLevel() * (o.pet.level - 1);
                NamespacedKey key = new NamespacedKey(plugin, "passive_" + p.attribute());
                inst.removeModifier(key);
                inst.addTransientModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
            }
        }
    }

    /** Removes every attribute change this plugin made to the player. */
    public void clearPassives(Player player) {
        for (Attribute attr : Registry.ATTRIBUTE) {
            AttributeInstance inst = player.getAttribute(attr);
            if (inst == null) {
                continue;
            }
            for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
                if (m.getKey().getNamespace().equals(plugin.getName().toLowerCase(Locale.ROOT)) && m.getKey().getKey().startsWith("passive_")) {
                    inst.removeModifier(m);
                }
            }
        }
    }

    private void refreshEffects(Player player, Out o, PetSpecies sp) {
        if (sulking(o.pet)) {
            return;
        }
        for (PetSpecies.Passive p : sp.passives()) {
            if (o.pet.level < p.minLevel() || !"effect".equals(p.type())) {
                continue;
            }
            PotionEffectType t = Registry.EFFECT.get(NamespacedKey.minecraft(p.effect()));
            if (t != null) {
                player.addPotionEffect(new PotionEffect(t, 80, p.amplifier(), true, false, false));
            }
        }
    }

    // ------------------------------------------------------------------ behaviour

    static LivingEntity nearestEnemy(Location at, double radius) {
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : at.getWorld().getNearbyEntities(at, radius, radius, radius)) {
            if (e instanceof LivingEntity le && e instanceof Enemy && !(e instanceof Player) && le.isValid()) {
                double d = e.getLocation().distanceSquared(at);
                if (d < bestD) {
                    bestD = d;
                    best = le;
                }
            }
        }
        return best;
    }

    /** One step for every pet that is out; the plugin calls this every 10 ticks. */
    public void tick() {
        long now = System.currentTimeMillis();
        for (Out o : new ArrayList<>(out.values())) {
            Player owner = Bukkit.getPlayer(o.owner);
            if (owner == null || !owner.isOnline() || owner.isDead()) {
                dismiss(o.owner, false);
                continue;
            }
            PetSpecies sp = catalog.get(o.pet.species);
            if (sp == null) {
                dismiss(o.owner, true);
                continue;
            }
            Account a = accounts.get(o.owner);
            if (!o.entity.isValid()) {
                o.entity.remove();
                if (!resummonAfterLoss(owner, o)) {
                    continue;
                }
                continue;
            }
            Location pl = owner.getLocation();
            Location el = o.entity.getLocation();
            if (settings.blockInCombat() && hooks.tagged(o.owner) && a != null && a.mode == Mode.DEFEND) {
                o.target = null; // a player fight is not a reason for the pet to join in
            }
            if (!el.getWorld().equals(pl.getWorld()) || el.distanceSquared(pl) > square(settings.teleportDistance())) {
                o.entity.teleport(behind(owner));
                o.entity.getPathfinder().stopPathfinding();
            } else {
                LivingEntity target = a != null && a.mode == Mode.DEFEND && !sulking(o.pet) ? pickTarget(o, owner) : null;
                if (target != null) {
                    attack(o, sp, target, now);
                } else if (el.distanceSquared(pl) > square(settings.followDistance())) {
                    o.entity.getPathfinder().moveTo(pl, 1.0);
                }
            }
            if (now - o.happinessTick >= settings.happinessDecayMinutes() * 60_000L) {
                o.happinessTick = now;
                if (o.pet.happiness > 0) {
                    o.pet.happiness--;
                    o.pet.touch();
                    if (o.pet.happiness == settings.sulkBelow() - 1) {
                        applyPassives(owner, o, sp);
                        messages.send(owner, "sulking", Placeholders.of("name", o.pet.name));
                    }
                }
            }
            if (now - o.lastDamaged > 4000 && o.entity.getHealth() < o.entity.getMaxHealth()) {
                o.entity.setHealth(Math.min(o.entity.getMaxHealth(), o.entity.getHealth() + 0.5));
            }
            refreshEffects(owner, o, sp);
        }
    }

    private boolean resummonAfterLoss(Player owner, Out o) {
        out.remove(o.owner);
        clearPassives(owner);
        return summon(owner, o.pet) == Result.OK;
    }

    private static double square(double v) {
        return v * v;
    }

    private LivingEntity pickTarget(Out o, Player owner) {
        if (o.target != null) {
            Entity e = Bukkit.getEntity(o.target);
            if (e instanceof LivingEntity le && le.isValid() && le.getWorld().equals(owner.getWorld())
                    && le.getLocation().distanceSquared(owner.getLocation()) <= square(settings.defendRadius())) {
                return le;
            }
            o.target = null;
        }
        Location at = owner.getLocation();
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : at.getWorld().getNearbyEntities(at, settings.defendRadius(), settings.defendRadius(), settings.defendRadius())) {
            if (e instanceof Mob m && e instanceof Enemy && m.isValid() && owner.getUniqueId().equals(m.getTarget() == null ? null : m.getTarget().getUniqueId())) {
                double d = e.getLocation().distanceSquared(at);
                if (d < bestD) {
                    bestD = d;
                    best = m;
                }
            }
        }
        if (best != null) {
            o.target = best.getUniqueId();
        }
        return best;
    }

    private void attack(Out o, PetSpecies sp, LivingEntity target, long now) {
        double dist = o.entity.getLocation().distance(target.getLocation());
        if (dist > 2.6) {
            o.entity.getPathfinder().moveTo(target.getLocation(), 1.2);
            return;
        }
        if (now < o.nextAttack) {
            return;
        }
        o.nextAttack = now + (long) (settings.attackCooldownSeconds() * 1000);
        target.damage(Math.max(0.5, sp.damageAt(o.pet.level)), o.entity);
        o.entity.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 6, 0.3, 0.3, 0.3, 0.1);
    }

    // ------------------------------------------------------------------ damage from mobs

    /** Called when something other than the owner would bring the pet below zero. */
    public void down(Player owner, Out o) {
        PetData pet = o.pet;
        pet.downedUntil = System.currentTimeMillis() + settings.downedSeconds() * 1000L;
        pet.happiness = Math.max(0, pet.happiness - 10);
        pet.touch();
        downs++;
        dismiss(owner.getUniqueId(), true);
        store.save(pet);
        pet.dirty = false;
        messages.send(owner, "downed", Placeholders.create().add("name", pet.name).add("seconds", settings.downedSeconds()));
    }

    public void markDamaged(UUID owner) {
        Out o = out.get(owner);
        if (o != null) {
            o.lastDamaged = System.currentTimeMillis();
        }
    }

    // ------------------------------------------------------------------ saving and shutdown

    public void saveDirty() {
        for (Account a : accounts.values()) {
            for (PetData p : a.pets) {
                if (p.dirty) {
                    p.dirty = false;
                    store.save(p);
                }
            }
        }
    }

    /** Removes every pet entity (plugin disable) and writes what is still pending. */
    public void shutdown() {
        for (UUID id : new ArrayList<>(out.keySet())) {
            dismiss(id, false);
        }
        saveDirty();
    }

    /** Removes pet entities that this run does not own: leftovers of a crash or of a plugin reload. */
    public int purgeStray(List<Entity> entities) {
        int n = 0;
        for (Entity e : entities) {
            if (isPetEntity(e) && ownerOf(e) == null) {
                e.remove();
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ eggs

    public ItemStack egg(String speciesId, int level) {
        PetSpecies sp = catalog.get(speciesId);
        if (sp == null) {
            return null;
        }
        String hex = settings.rarityColors().getOrDefault(sp.rarity(), "#AAAAAA");
        var ph = Placeholders.create().parsed("name", sp.name()).add("level", level).parsed("color", "<" + hex + ">").add("rarity", sp.rarity());
        ItemStack item = dev.nexus.core.item.ItemBuilder.of(org.bukkit.Material.TURTLE_EGG).name("<color><name> Egg", ph)
                .lore(List.of("<gray>Level <white><level> <dark_gray>(<rarity>)", "", "<gray>Right-click to hatch."), ph).glow(true).build();
        var meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(eggKey, PersistentDataType.STRING, sp.id() + ":" + level);
        item.setItemMeta(meta);
        return item;
    }

    /** {species, level} of an egg item, or null. */
    public String[] eggOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        String s = item.getItemMeta().getPersistentDataContainer().get(eggKey, PersistentDataType.STRING);
        return s == null ? null : s.split(":");
    }

    public List<PetData> sortedByLevel(UUID id) {
        List<PetData> list = new ArrayList<>(owned(id));
        list.sort(Comparator.comparingInt((PetData p) -> p.level).reversed().thenComparingLong(p -> p.id));
        return list;
    }
}
