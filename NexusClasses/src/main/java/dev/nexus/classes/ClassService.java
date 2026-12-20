package dev.nexus.classes;

import dev.nexus.classes.event.ClassAbilityEvent;
import dev.nexus.classes.event.ClassChangeEvent;
import dev.nexus.classes.event.ClassLevelUpEvent;
import dev.nexus.core.ability.AbilityAction;
import dev.nexus.core.ability.AbilityType;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.Placeholders;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Class choice, progress, attributes and abilities. Other plugins read it through the service registered with the
 * ServicesManager ({@link #classOf}, {@link #roleOf}, {@link #addXp}).
 */
public final class ClassService {

    public enum Result { OK, UNKNOWN, ALREADY, COOLDOWN, IN_COMBAT, NO_MONEY, NO_ECONOMY, ORIGIN, CANCELLED, NOT_LOADED, LOW_LEVEL, NO_SPEC, SPEC_TAKEN, NO_CLASS,
        NO_ABILITY, NO_PERMISSION, LOCKED, SWAP_LOCK, ABILITY_COOLDOWN, WORLD, REGION, FAILED, NO_SLOT }

    public record Cast(Result result, long waitMs, ClassDef.AbilityDef ability) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ClassStore store;
    private final Bridges bridges;
    private final Map<UUID, PlayerClass> cache = new ConcurrentHashMap<>();
    private volatile ClassCatalog catalog;
    private volatile ClassSettings settings;
    private final String namespace;
    private boolean casting;

    public ClassService(Plugin plugin, NexusAPI nexus, ClassStore store, ClassCatalog catalog, ClassSettings settings, Bridges bridges) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.catalog = catalog;
        this.settings = settings;
        this.bridges = bridges;
        this.namespace = plugin.getName().toLowerCase(Locale.ROOT);
    }

    public void update(ClassCatalog catalog, ClassSettings settings) {
        this.catalog = catalog;
        this.settings = settings;
    }

    public ClassCatalog catalog() {
        return catalog;
    }

    public ClassSettings settings() {
        return settings;
    }

    public ClassStore store() {
        return store;
    }

    public boolean casting() {
        return casting;
    }

    // ---- reading ----

    public PlayerClass data(UUID uuid) {
        return cache.get(uuid);
    }

    public ClassDef classOf(UUID uuid) {
        PlayerClass d = cache.get(uuid);
        return d == null ? null : catalog.get(d.current);
    }

    public Role roleOf(UUID uuid) {
        ClassDef c = classOf(uuid);
        return c == null ? null : c.role();
    }

    public int levelOf(UUID uuid) {
        PlayerClass d = cache.get(uuid);
        PlayerClass.Progress p = d == null ? null : d.current();
        return p == null ? 0 : p.level;
    }

    public String specOf(UUID uuid) {
        PlayerClass d = cache.get(uuid);
        PlayerClass.Progress p = d == null ? null : d.current();
        return p == null ? "" : p.spec;
    }

    /** Abilities the player's class and specialisation offer, locked ones included. */
    public List<ClassDef.AbilityDef> abilitiesOf(UUID uuid) {
        ClassDef c = classOf(uuid);
        if (c == null) {
            return List.of();
        }
        String spec = specOf(uuid);
        List<ClassDef.AbilityDef> out = new ArrayList<>();
        for (ClassDef.AbilityDef a : c.abilities()) {
            if (a.spec().isEmpty() || a.spec().equals(spec)) {
                out.add(a);
            }
        }
        return out;
    }

    public boolean unlocked(UUID uuid, ClassDef.AbilityDef a) {
        return levelOf(uuid) >= a.unlockLevel();
    }

    // ---- loading ----

    /** Loads the player's data; call after join. The attributes are applied on the main thread when it arrives. */
    public void load(Player player) {
        UUID id = player.getUniqueId();
        store.load(id).whenComplete((data, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Could not load the class of " + player.getName() + ": " + err.getMessage());
                return;
            }
            if (!player.isOnline()) {
                return;
            }
            cache.put(id, data);
            apply(player);
        }));
    }

    public void unload(Player player) {
        clearAttributes(player);
        cache.remove(player.getUniqueId());
    }

    // ---- choosing ----

    public Result choose(Player player, String classId, boolean admin) {
        UUID id = player.getUniqueId();
        PlayerClass d = cache.get(id);
        if (d == null) {
            return Result.NOT_LOADED;
        }
        ClassDef def = catalog.get(classId);
        if (def == null) {
            return Result.UNKNOWN;
        }
        if (def.id().equals(d.current)) {
            return Result.ALREADY;
        }
        if (!admin) {
            String node = "nexusclasses.class." + def.id();
            if (player.isPermissionSet(node) && !player.hasPermission(node)) {
                return Result.NO_PERMISSION;
            }
            if (d.current != null && !player.hasPermission("nexusclasses.switch")) {
                return Result.NO_PERMISSION;
            }
            if (settings.blockSwitchInCombat() && d.current != null && bridges.inCombat(id)) {
                return Result.IN_COMBAT;
            }
            if (d.current != null && nexus.cooldowns().isActive(id, "nexusclasses:switch")) {
                return Result.COOLDOWN;
            }
            String origin = nexus.placeholders().resolve(player, "origins_id");
            if (origin != null && def.incompatible().contains(origin.toLowerCase(Locale.ROOT))) {
                return Result.ORIGIN;
            }
        }
        ClassChangeEvent event = new ClassChangeEvent(player, d.current, def.id());
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return Result.CANCELLED;
        }
        boolean first = !d.progress.containsKey(def.id());
        if (first && !admin && def.price() > 0) {
            if (!nexus.economy().isAvailable()) {
                return Result.NO_ECONOMY;
            }
            if (!nexus.economy().withdraw(player, def.price()).success()) {
                return Result.NO_MONEY;
            }
        }
        d.current = def.id();
        d.chosenAt = System.currentTimeMillis();
        d.selectedSlot = 0;
        PlayerClass.Progress p = d.progress.computeIfAbsent(def.id(), k -> new PlayerClass.Progress());
        fillLoadout(def, p);
        store.savePlayer(id, d);
        store.saveProgress(id, def.id(), p);
        if (!admin && settings.switchCooldownHours() > 0) {
            nexus.cooldowns().setPersistent(id, "nexusclasses:switch", settings.switchCooldownHours() * 3_600_000L);
        }
        // A fresh start for casting: nothing carries over from the old class.
        if (settings.swapLockSeconds() > 0) {
            nexus.cooldowns().set(id, "nexusclasses:swaplock", settings.swapLockSeconds() * 1000L);
        }
        apply(player);
        return Result.OK;
    }

    private void fillLoadout(ClassDef def, PlayerClass.Progress p) {
        boolean any = false;
        for (String s : p.loadout) {
            any |= s != null;
        }
        if (any) {
            return;
        }
        int slot = 0;
        for (ClassDef.AbilityDef a : def.abilities()) {
            if (a.spec().isEmpty() && slot < settings.loadoutSlots()) {
                p.loadout[slot++] = a.id();
            }
        }
    }

    public Result chooseSpec(Player player, String specId, boolean free) {
        UUID id = player.getUniqueId();
        PlayerClass d = cache.get(id);
        ClassDef def = classOf(id);
        if (d == null || def == null) {
            return Result.NO_CLASS;
        }
        ClassDef.SpecDef spec = def.specs().get(specId.toLowerCase(Locale.ROOT));
        if (spec == null) {
            return Result.NO_SPEC;
        }
        PlayerClass.Progress p = d.current();
        if (p.level < def.specLevel()) {
            return Result.LOW_LEVEL;
        }
        if (spec.id().equals(p.spec)) {
            return Result.ALREADY;
        }
        if (!p.spec.isEmpty() && !free) {
            if (settings.specChangeCost() > 0) {
                if (!nexus.economy().isAvailable()) {
                    return Result.NO_ECONOMY;
                }
                if (!nexus.economy().withdraw(player, settings.specChangeCost()).success()) {
                    return Result.NO_MONEY;
                }
            }
        }
        p.spec = spec.id();
        // Loadout entries of the old specialisation are dropped.
        for (int i = 0; i < p.loadout.length; i++) {
            ClassDef.AbilityDef a = p.loadout[i] == null ? null : def.ability(p.loadout[i]);
            if (a != null && !a.spec().isEmpty() && !a.spec().equals(p.spec)) {
                p.loadout[i] = null;
            }
        }
        store.saveProgress(id, def.id(), p);
        apply(player);
        return Result.OK;
    }

    public Result reset(UUID id) {
        PlayerClass d = cache.remove(id);
        Player online = plugin.getServer().getPlayer(id);
        if (online != null) {
            clearAttributes(online);
        }
        store.reset(id);
        nexus.cooldowns().clearPersistent(id, "nexusclasses:switch");
        if (online != null) {
            load(online);
        }
        return d == null ? Result.NOT_LOADED : Result.OK;
    }

    // ---- progress ----

    public void addXp(Player player, double amount) {
        PlayerClass d = cache.get(player.getUniqueId());
        ClassDef def = d == null ? null : catalog.get(d.current);
        PlayerClass.Progress p = def == null ? null : d.current();
        if (p == null || amount <= 0) {
            return;
        }
        if (p.level >= def.maxLevel()) {
            p.total += amount;
            return;
        }
        p.xp += amount;
        p.total += amount;
        boolean leveled = false;
        while (p.level < def.maxLevel() && p.xp >= settings.xpFor(p.level)) {
            p.xp -= settings.xpFor(p.level);
            p.level++;
            leveled = true;
            plugin.getServer().getPluginManager().callEvent(new ClassLevelUpEvent(player, def.id(), p.level));
        }
        if (p.level >= def.maxLevel()) {
            p.xp = 0;
        }
        if (leveled) {
            store.saveProgress(player.getUniqueId(), def.id(), p);
            apply(player);
        }
    }

    /** Writes progress of every online player (the XP between level-ups is only kept in memory until then). */
    public void saveAll() {
        for (Map.Entry<UUID, PlayerClass> e : cache.entrySet()) {
            PlayerClass.Progress p = e.getValue().current();
            if (p != null) {
                store.saveProgress(e.getKey(), e.getValue().current, p);
            }
        }
    }

    public void save(UUID id) {
        PlayerClass d = cache.get(id);
        PlayerClass.Progress p = d == null ? null : d.current();
        if (p != null) {
            store.saveProgress(id, d.current, p);
        }
    }

    // ---- attributes ----

    /** Replaces the player's class modifiers with the ones for the current class, level and specialisation. */
    public void apply(Player player) {
        clearAttributes(player);
        PlayerClass d = cache.get(player.getUniqueId());
        ClassDef def = d == null ? null : catalog.get(d.current);
        PlayerClass.Progress p = def == null ? null : d.current();
        if (p == null) {
            return;
        }
        List<ClassDef.AttributeRule> rules = new ArrayList<>(def.attributes());
        ClassDef.SpecDef spec = def.specs().get(p.spec);
        if (spec != null) {
            rules.addAll(spec.attributes());
        }
        Map<String, Double> sums = new LinkedHashMap<>();
        int i = 0;
        for (ClassDef.AttributeRule r : rules) {
            AttributeInstance inst = player.getAttribute(r.attribute());
            if (inst == null) {
                i++;
                continue;
            }
            double value = r.at(p.level);
            Double cap = settings.attributeCaps().get(r.attribute());
            if (cap != null && Math.abs(value) > cap) {
                value = Math.copySign(cap, value);
            }
            inst.addTransientModifier(new AttributeModifier(new NamespacedKey(plugin, "class_" + i), value, r.operation(), EquipmentSlotGroup.ANY));
            i++;
        }
        AttributeInstance health = player.getAttribute(Attribute.MAX_HEALTH);
        if (health != null && player.getHealth() > health.getValue()) {
            player.setHealth(health.getValue());
        }
    }

    public void clearAttributes(Player player) {
        for (Attribute attr : org.bukkit.Registry.ATTRIBUTE) {
            AttributeInstance inst = player.getAttribute(attr);
            if (inst == null) {
                continue;
            }
            for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
                if (m.getKey().getNamespace().equals(namespace) && m.getKey().getKey().startsWith("class_")) {
                    inst.removeModifier(m);
                }
            }
        }
    }

    public void clearAll() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            clearAttributes(p);
        }
    }

    // ---- abilities ----

    public static String cooldownKey(ClassDef def, ClassDef.AbilityDef a) {
        return "nexusclasses:" + def.id() + ":" + a.id();
    }

    public long cooldownLeft(Player player, ClassDef def, ClassDef.AbilityDef a) {
        return nexus.cooldowns().remaining(player.getUniqueId(), cooldownKey(def, a));
    }

    /** The ability in the given loadout slot (0-based), or null. */
    public ClassDef.AbilityDef inSlot(UUID uuid, int slot) {
        PlayerClass d = cache.get(uuid);
        ClassDef def = d == null ? null : catalog.get(d.current);
        PlayerClass.Progress p = def == null ? null : d.current();
        if (p == null || slot < 0 || slot >= settings.loadoutSlots() || p.loadout[slot] == null) {
            return null;
        }
        ClassDef.AbilityDef a = def.ability(p.loadout[slot]);
        return a == null || (!a.spec().isEmpty() && !a.spec().equals(p.spec)) ? null : a;
    }

    public Result assign(Player player, int slot, String abilityId) {
        UUID id = player.getUniqueId();
        PlayerClass d = cache.get(id);
        ClassDef def = classOf(id);
        if (d == null || def == null) {
            return Result.NO_CLASS;
        }
        if (slot < 0 || slot >= settings.loadoutSlots()) {
            return Result.NO_SLOT;
        }
        PlayerClass.Progress p = d.current();
        if (abilityId == null || abilityId.isEmpty() || abilityId.equals("-")) {
            p.loadout[slot] = null;
        } else {
            ClassDef.AbilityDef a = def.ability(abilityId.toLowerCase(Locale.ROOT));
            if (a == null || (!a.spec().isEmpty() && !a.spec().equals(p.spec))) {
                return Result.NO_ABILITY;
            }
            if (!unlocked(id, a)) {
                return Result.LOCKED;
            }
            for (int i = 0; i < p.loadout.length; i++) {
                if (a.id().equals(p.loadout[i])) {
                    p.loadout[i] = null; // one ability sits in one slot only
                }
            }
            p.loadout[slot] = a.id();
        }
        store.saveProgress(id, def.id(), p);
        return Result.OK;
    }

    public void select(Player player, int slot) {
        PlayerClass d = cache.get(player.getUniqueId());
        if (d != null && slot >= 0 && slot < settings.loadoutSlots()) {
            d.selectedSlot = slot;
            store.savePlayer(player.getUniqueId(), d);
        }
    }

    public int selected(UUID uuid) {
        PlayerClass d = cache.get(uuid);
        return d == null ? 0 : Math.min(d.selectedSlot, settings.loadoutSlots() - 1);
    }

    /** Casts the ability in a loadout slot. Cooldowns only start when the ability actually did something. */
    public Cast cast(Player player, int slot) {
        UUID id = player.getUniqueId();
        ClassDef def = classOf(id);
        if (def == null) {
            return new Cast(Result.NO_CLASS, 0, null);
        }
        ClassDef.AbilityDef a = inSlot(id, slot);
        if (a == null) {
            return new Cast(Result.NO_ABILITY, 0, null);
        }
        return cast(player, def, a);
    }

    public Cast cast(Player player, ClassDef def, ClassDef.AbilityDef a) {
        UUID id = player.getUniqueId();
        if (casting) {
            return new Cast(Result.FAILED, 0, a);
        }
        if (!unlocked(id, a)) {
            return new Cast(Result.LOCKED, 0, a);
        }
        if (settings.disabledWorlds().contains(player.getWorld().getName())) {
            return new Cast(Result.WORLD, 0, a);
        }
        if (nexus.regions().denies(player.getLocation(), "class-abilities", player)) {
            return new Cast(Result.REGION, 0, a);
        }
        long swap = nexus.cooldowns().remaining(id, "nexusclasses:swaplock");
        if (swap > 0) {
            return new Cast(Result.SWAP_LOCK, swap, a);
        }
        long cd = cooldownLeft(player, def, a);
        if (cd > 0) {
            return new Cast(Result.ABILITY_COOLDOWN, cd, a);
        }
        if (a.action().unavailable()) {
            return new Cast(Result.FAILED, 0, a);
        }
        ClassAbilityEvent event = new ClassAbilityEvent(player, def, a);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return new Cast(Result.CANCELLED, 0, a);
        }
        boolean ok;
        casting = true;
        try {
            ok = scaled(player, def, a).run(player, null);
        } finally {
            casting = false;
        }
        if (!ok) {
            return new Cast(Result.FAILED, 0, a);
        }
        if (a.cooldownSeconds() > 0 && !player.hasPermission("nexusclasses.bypass.cooldown")) {
            nexus.cooldowns().setPersistent(id, cooldownKey(def, a), a.cooldownSeconds() * 1000L);
        }
        PlayerClass.Progress p = cache.get(id).current();
        p.casts++;
        double xp = settings.xpSources().getOrDefault("ABILITY_CAST", 0.0);
        if (xp > 0) {
            addXp(player, xp);
        }
        bridges.count("classes.cast." + def.id());
        return new Cast(Result.OK, 0, a);
    }

    /** The ability with its numbers scaled by the class multipliers and level, then limited by the configured caps. */
    public AbilityAction scaled(Player player, ClassDef def, ClassDef.AbilityDef a) {
        int level = Math.max(1, levelOf(player.getUniqueId()));
        double power = 1 + settings.powerPerLevel() * (level - 1);
        Map<String, Object> params = new HashMap<>(a.action().params());
        if (params.get("damage") instanceof Double dmg) {
            params.put("damage", Math.min(settings.damageCap(), dmg * power * def.damageMultiplier()));
        }
        if (a.action().type() == AbilityType.HEAL && params.get("amount") instanceof Double amount) {
            params.put("amount", Math.min(settings.healCap(), amount * power * def.healMultiplier()));
        }
        return new AbilityAction(a.action().type(), Map.copyOf(params));
    }

    // ---- balance ----

    /** What a level of a class is worth, computed from the configuration alone so the same input always gives the same output. */
    public List<String> simulate(ClassDef def, int level) {
        List<String> out = new ArrayList<>();
        out.add(def.name() + " level " + level + " (" + def.role().name().toLowerCase(Locale.ROOT) + ")");
        for (ClassDef.AttributeRule r : def.attributes()) {
            double v = r.at(level);
            Double cap = settings.attributeCaps().get(r.attribute());
            if (cap != null && Math.abs(v) > cap) {
                v = Math.copySign(cap, v);
            }
            out.add("  " + r.attribute().getKey().getKey() + " " + fmt(v) + " (" + r.operation().name().toLowerCase(Locale.ROOT) + ")");
        }
        double power = 1 + settings.powerPerLevel() * (level - 1);
        for (ClassDef.AbilityDef a : def.abilities()) {
            if (a.unlockLevel() > level) {
                continue;
            }
            StringBuilder line = new StringBuilder("  ability " + a.id() + " every " + a.cooldownSeconds() + "s");
            if (a.action().params().get("damage") instanceof Double dmg) {
                double v = Math.min(settings.damageCap(), dmg * power * def.damageMultiplier());
                line.append(", damage ").append(fmt(v));
                if (a.cooldownSeconds() > 0) {
                    line.append(" (").append(fmt(v / a.cooldownSeconds())).append("/s)");
                }
            }
            if (a.action().type() == AbilityType.HEAL && a.action().params().get("amount") instanceof Double amount) {
                line.append(", heal ").append(fmt(Math.min(settings.healCap(), amount * power * def.healMultiplier())));
            }
            out.add(line.toString());
        }
        return out;
    }

    private static String fmt(double v) {
        return Math.abs(v - Math.rint(v)) < 1e-9 ? String.valueOf((long) Math.rint(v)) : String.format(Locale.ROOT, "%.2f", v);
    }

    public Placeholders placeholders(Player player) {
        ClassDef def = classOf(player.getUniqueId());
        PlayerClass d = cache.get(player.getUniqueId());
        Placeholders ph = Placeholders.create();
        if (def == null || d == null) {
            return ph.add("class", "-").add("level", 0).add("role", "-");
        }
        PlayerClass.Progress p = d.current();
        ClassDef.SpecDef spec = def.specs().get(p.spec);
        return ph.parsed("class", def.name()).add("class_id", def.id()).add("level", p.level).add("max_level", def.maxLevel())
                .add("role", def.role().name().toLowerCase(Locale.ROOT)).add("xp", (long) p.xp).add("xp_needed", p.level >= def.maxLevel() ? 0 : (long) settings.xpFor(p.level))
                .add("spec", spec == null ? "-" : spec.name()).add("casts", p.casts);
    }
}
