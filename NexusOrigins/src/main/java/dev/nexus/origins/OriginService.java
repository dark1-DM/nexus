package dev.nexus.origins;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.origins.event.OriginAbilityEvent;
import dev.nexus.origins.event.OriginChangeEvent;
import dev.nexus.origins.event.OriginLevelUpEvent;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Origins: picking and switching, attributes, conditional effects, passive strengths and weaknesses, abilities,
 * levels and statistics. Call on the main thread.
 * <p>
 * Attribute changes are transient modifiers under the key {@code nexusorigins:origin} (never saved into player
 * files), re-applied on join, respawn, level-up and switch, and removed when the plugin stops. Effects are short,
 * ambient and refreshed by a timer, so they vanish on their own when the condition ends; stronger or longer effects
 * from potions are never touched.
 */
public final class OriginService implements Listener {

    private final NexusOrigins plugin;
    private final NexusAPI nexus;
    private final OriginRepository repository;
    private final Map<UUID, PlayerOrigin> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> lastTick = new java.util.concurrent.ConcurrentHashMap<>();
    private final NamespacedKey modifierKey;

    public OriginService(NexusOrigins plugin, NexusAPI nexus, OriginRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
        this.modifierKey = new NamespacedKey(plugin, "origin");
    }

    private OriginCatalog catalog() {
        return plugin.catalog();
    }

    private org.bukkit.configuration.file.YamlConfiguration cfg() {
        return plugin.settingsFile().raw();
    }

    public OriginRepository repository() {
        return repository;
    }

    // ------------------------------------------------------------------ loading and saving

    public CompletableFuture<PlayerOrigin> load(Player player) {
        UUID uuid = player.getUniqueId();
        CompletableFuture<PlayerOrigin> out = new CompletableFuture<>();
        repository.load(uuid).whenComplete((data, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load the origin of " + player.getName() + ": " + error);
                out.completeExceptionally(error);
                return;
            }
            if (player.isOnline()) {
                if (data.origin != null && catalog().get(data.origin) == null) {
                    plugin.getLogger().warning(player.getName() + "'s origin '" + data.origin + "' no longer exists in origins.yml;"
                            + " they can pick a new one (their progress is kept).");
                    data.origin = null;
                    data.dirty = true;
                }
                cache.put(uuid, data);
                lastTick.put(uuid, System.currentTimeMillis());
                apply(player);
                if (data.origin == null && cfg().getBoolean("selection.open-on-join", true)
                        && nexus.permissions().has(player, "nexusorigins.use")) {
                    long delay = Math.max(1, cfg().getLong("selection.open-delay-ticks", 40));
                    plugin.getServer().getScheduler().runTaskLater(plugin, () -> plugin.openSelection(player), delay);
                }
            }
            out.complete(data);
        }));
        return out;
    }

    public PlayerOrigin data(UUID uuid) {
        return cache.get(uuid);
    }

    public boolean isLoaded(UUID uuid) {
        return cache.containsKey(uuid);
    }

    /** The player's current origin, or null (none picked, or not loaded). */
    public Origin origin(UUID uuid) {
        PlayerOrigin d = cache.get(uuid);
        return d == null ? null : catalog().get(d.origin);
    }

    /** UUIDs with loaded data (for the staggered autosave). */
    public java.util.List<UUID> loadedPlayers() {
        return java.util.List.copyOf(cache.keySet());
    }

    public CompletableFuture<Void> saveAll() {
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (UUID uuid : new ArrayList<>(cache.keySet())) {
            all.add(save(uuid));
        }
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new));
    }

    public CompletableFuture<Void> save(UUID uuid) {
        PlayerOrigin d = cache.get(uuid);
        if (d == null) {
            return CompletableFuture.completedFuture(null);
        }
        trackTime(uuid, d);
        Map<String, double[]> rows = new HashMap<>();
        d.progress.forEach((id, p) -> {
            if (p.dirty) {
                rows.put(id, new double[]{p.level, p.xp, p.total, p.timeMillis, p.abilityUses});
                p.dirty = false;
            }
        });
        boolean player = d.dirty;
        d.dirty = false;
        if (rows.isEmpty() && !player) {
            return CompletableFuture.completedFuture(null);
        }
        if (nexus.database().isClosed()) {
            plugin.getLogger().warning("Could not save the origin of " + uuid + ": the database was already closed.");
            return CompletableFuture.completedFuture(null);
        }
        try {
            return repository.save(uuid, d.origin, d.switches, d.lastSwitch, d.pickedAt, player, rows).exceptionally(err -> {
                plugin.getLogger().warning("Could not save the origin of " + uuid + ": " + err);
                return null;
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            plugin.getLogger().warning("Could not save the origin of " + uuid + ": the database is shutting down.");
            return CompletableFuture.completedFuture(null);
        }
    }

    /** Adds the time since the last check to the current origin's play time. */
    private void trackTime(UUID uuid, PlayerOrigin d) {
        long now = System.currentTimeMillis();
        Long last = lastTick.put(uuid, now);
        PlayerOrigin.Progress p = d.current();
        if (last != null && p != null && plugin.getServer().getPlayer(uuid) != null) {
            p.timeMillis += Math.max(0, now - last);
            p.dirty = true;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        save(uuid);
        removeAttributes(event.getPlayer());
        cache.remove(uuid);
        lastTick.remove(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                apply(p);
            }
        });
    }

    // ------------------------------------------------------------------ picking and switching

    public enum ChangeResult { OK, UNKNOWN, NOT_LOADED, SAME, NO_PERMISSION, SWITCHING_OFF, COOLDOWN, NO_MONEY, CANCELLED }

    /** Money a switch costs this player now (0 for a free first pick). */
    public double cost(PlayerOrigin d) {
        if (d.origin == null && d.switches == 0 && cfg().getBoolean("switching.first-pick-free", true)) {
            return 0;
        }
        return Math.max(0, cfg().getDouble("switching.cost", 0));
    }

    /** Milliseconds until the player may switch again (0 = now). */
    public long cooldown(Player player) {
        PlayerOrigin d = cache.get(player.getUniqueId());
        if (d == null || d.origin == null || nexus.permissions().has(player, "nexusorigins.bypass.cooldown")) {
            return 0;
        }
        return nexus.cooldowns().remaining(player.getUniqueId(), "nexusorigins:switch");
    }

    public boolean canUse(Player player, Origin origin) {
        return origin.permission().isEmpty() || nexus.permissions().has(player, origin.permission());
    }

    /**
     * Picks or switches origin. {@code forced} (admins) skips permissions, cooldown and cost.
     */
    public ChangeResult choose(Player player, Origin origin, boolean forced) {
        if (origin == null) {
            return ChangeResult.UNKNOWN;
        }
        PlayerOrigin d = cache.get(player.getUniqueId());
        if (d == null) {
            return ChangeResult.NOT_LOADED;
        }
        if (origin.id().equals(d.origin)) {
            return ChangeResult.SAME;
        }
        boolean switching = d.origin != null;
        double cost = forced ? 0 : cost(d);
        if (!forced) {
            if (!canUse(player, origin)) {
                return ChangeResult.NO_PERMISSION;
            }
            if (switching && (!cfg().getBoolean("switching.enabled", true) || !nexus.permissions().has(player, "nexusorigins.switch"))) {
                return ChangeResult.SWITCHING_OFF;
            }
            if (switching && cooldown(player) > 0) {
                return ChangeResult.COOLDOWN;
            }
            if (cost > 0 && (!nexus.economy().isAvailable() || !nexus.economy().has(player, cost))) {
                return ChangeResult.NO_MONEY;
            }
        }
        OriginChangeEvent event = new OriginChangeEvent(player, d.origin, origin.id(),
                forced ? OriginChangeEvent.Reason.ADMIN : switching ? OriginChangeEvent.Reason.SWITCH : OriginChangeEvent.Reason.PICK);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return ChangeResult.CANCELLED;
        }
        if (cost > 0) {
            EconomyResult paid = nexus.economy().withdraw(player, cost);
            if (!paid.success()) {
                return ChangeResult.NO_MONEY;
            }
        }
        trackTime(player.getUniqueId(), d);
        if (switching && !cfg().getBoolean("switching.keep-progress", true)) {
            PlayerOrigin.Progress old = d.progress.get(d.origin);
            if (old != null) {
                old.level = 1;
                old.xp = 0;
                old.dirty = true;
            }
        }
        clearEffects(player, catalog().get(d.origin));
        d.origin = origin.id();
        long now = System.currentTimeMillis();
        if (switching) {
            d.switches++;
            d.lastSwitch = now;
        }
        if (d.pickedAt == 0 || switching) {
            d.pickedAt = now;
        }
        d.dirty = true;
        d.current().dirty = true;
        long cd = Math.max(0, cfg().getLong("switching.cooldown-seconds", 86400)) * 1000;
        if (!forced && cd > 0) {
            nexus.cooldowns().setPersistent(player.getUniqueId(), "nexusorigins:switch", cd);
        }
        apply(player);
        save(player.getUniqueId());
        return ChangeResult.OK;
    }

    /** Removes a player's origin and all origin progress (online or offline); they pick again. Completes on the main thread. */
    public CompletableFuture<Void> reset(UUID uuid) {
        PlayerOrigin d = cache.get(uuid);
        Player online = plugin.getServer().getPlayer(uuid);
        if (d != null) {
            if (online != null) {
                clearEffects(online, catalog().get(d.origin));
            }
            d.origin = null;
            d.progress.clear();
            d.switches = 0;
            d.lastSwitch = 0;
            d.pickedAt = 0;
            d.dirty = false;
        }
        nexus.cooldowns().clearPersistent(uuid, "nexusorigins:switch");
        CompletableFuture<Void> out = new CompletableFuture<>();
        repository.delete(uuid).whenComplete((v, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (online != null && online.isOnline()) {
                apply(online);
                if (cfg().getBoolean("selection.open-on-join", true)) {
                    plugin.openSelection(online);
                }
            }
            if (err != null) {
                out.completeExceptionally(err);
            } else {
                out.complete(null);
            }
        }));
        return out;
    }

    // ------------------------------------------------------------------ attributes and effects

    /** Re-applies attributes, effects and the recipe book for the player's current origin and level. */
    public void apply(Player player) {
        removeAttributes(player);
        Origin origin = origin(player.getUniqueId());
        plugin.recipes().updateBook(player);
        if (origin == null) {
            return;
        }
        int level = cache.get(player.getUniqueId()).level();
        Map<Attribute, List<Origin.AttributeMod>> byAttr = new HashMap<>();
        for (Origin.AttributeMod m : origin.attributes()) {
            byAttr.computeIfAbsent(m.attribute(), k -> new ArrayList<>()).add(m);
        }
        byAttr.forEach((attr, mods) -> {
            AttributeInstance inst = player.getAttribute(attr);
            if (inst == null) {
                return;
            }
            for (int i = 0; i < mods.size(); i++) {
                Origin.AttributeMod m = mods.get(i);
                NamespacedKey key = i == 0 ? modifierKey : new NamespacedKey(plugin, "origin_" + i);
                inst.addTransientModifier(new AttributeModifier(key, m.at(level), m.operation(), EquipmentSlotGroup.ANY));
            }
        });
        AttributeInstance health = player.getAttribute(Attribute.MAX_HEALTH);
        if (health != null && player.getHealth() > health.getValue()) {
            player.setHealth(health.getValue());
        }
        tickEffects(player, origin, level);
    }

    private void removeAttributes(Player player) {
        for (Attribute attr : org.bukkit.Registry.ATTRIBUTE) {
            AttributeInstance inst = player.getAttribute(attr);
            if (inst == null) {
                continue;
            }
            for (AttributeModifier mod : new ArrayList<>(inst.getModifiers())) {
                if (mod.getKey().getNamespace().equals(modifierKey.getNamespace())) {
                    inst.removeModifier(mod);
                }
            }
        }
    }

    private int effectTicks() {
        return (int) Math.max(60, cfg().getLong("checks.interval-ticks", 20) * 3 + 20);
    }

    /** Timer: effects, sunlight and water weaknesses, play time. */
    public void tick() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            PlayerOrigin d = cache.get(p.getUniqueId());
            Origin origin = d == null ? null : catalog().get(d.origin);
            if (origin == null) {
                continue;
            }
            trackTime(p.getUniqueId(), d);
            if (p.isDead() || disabledWorld(p)) {
                continue;
            }
            tickEffects(p, origin, d.level());
            tickWeaknesses(p, origin, d.level());
        }
    }

    private boolean disabledWorld(Player p) {
        return cfg().getStringList("disabled-worlds").contains(p.getWorld().getName());
    }

    private void tickEffects(Player player, Origin origin, int level) {
        int duration = effectTicks();
        for (Origin.ConditionalEffect e : origin.effects()) {
            boolean on = level >= e.fromLevel() && holds(player, e.condition());
            PotionEffect current = player.getPotionEffect(e.effect());
            if (on) {
                if (current != null && (current.getAmplifier() > e.amplifier()
                        || (current.getAmplifier() == e.amplifier() && current.getDuration() > duration))) {
                    continue;
                }
                player.addPotionEffect(new PotionEffect(e.effect(), duration, e.amplifier(), true, false, true));
            } else if (ours(current, e.amplifier(), duration)) {
                player.removePotionEffect(e.effect());
            }
        }
    }

    private static boolean ours(PotionEffect current, int amplifier, int duration) {
        return current != null && current.isAmbient() && !current.hasParticles() && current.getAmplifier() == amplifier
                && current.getDuration() <= duration;
    }

    private void clearEffects(Player player, Origin origin) {
        if (origin == null) {
            return;
        }
        int duration = effectTicks();
        for (Origin.ConditionalEffect e : origin.effects()) {
            if (ours(player.getPotionEffect(e.effect()), e.amplifier(), duration)) {
                player.removePotionEffect(e.effect());
            }
        }
    }

    private void tickWeaknesses(Player player, Origin origin, int level) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        for (Origin.Passive p : origin.passives()) {
            if (level < p.fromLevel() || !holds(player, p.condition())) {
                continue;
            }
            if (p.type() == Origin.PassiveType.BURN_IN_SUNLIGHT && holds(player, Origin.Condition.SUNLIGHT)
                    && (player.getInventory().getHelmet() == null || player.getInventory().getHelmet().getType() == Material.AIR)
                    && !player.isInWater()) {
                player.setFireTicks(Math.max(player.getFireTicks(), (int) Math.round(p.value() * 20)));
            } else if (p.type() == Origin.PassiveType.WATER_DAMAGE && (player.isInWater() || holds(player, Origin.Condition.IN_RAIN))) {
                player.damage(p.value());
            }
        }
    }

    /** Whether a condition holds for the player right now. */
    public boolean holds(Player player, Origin.Condition c) {
        World w = player.getWorld();
        Block block = player.getLocation().getBlock();
        boolean day = w.getEnvironment() == World.Environment.NORMAL && w.isDayTime();
        return switch (c) {
            case ALWAYS -> true;
            case DAY -> day;
            case NIGHT -> w.getEnvironment() == World.Environment.NORMAL && !w.isDayTime();
            case IN_WATER -> player.isInWater();
            case ON_LAND -> !player.isInWater();
            case IN_RAIN -> !w.isClearWeather() && block.getLightFromSky() == 15 && w.getEnvironment() == World.Environment.NORMAL
                    && block.getTemperature() < 0.95 && block.getTemperature() > 0.15;
            case SUNLIGHT -> day && w.isClearWeather() && block.getLightFromSky() == 15;
            case UNDERGROUND -> block.getLightFromSky() == 0 && player.getLocation().getY() < w.getSeaLevel();
            case OVERWORLD -> w.getEnvironment() == World.Environment.NORMAL;
            case NETHER -> w.getEnvironment() == World.Environment.NETHER;
            case END -> w.getEnvironment() == World.Environment.THE_END;
            case SNEAKING -> player.isSneaking();
            case LOW_HEALTH -> {
                AttributeInstance a = player.getAttribute(Attribute.MAX_HEALTH);
                yield player.getHealth() <= (a == null ? 20 : a.getValue()) * 0.3;
            }
        };
    }

    // ------------------------------------------------------------------ passives

    private List<Origin.Passive> passives(Player player, Origin.PassiveType type) {
        PlayerOrigin d = cache.get(player.getUniqueId());
        Origin origin = d == null ? null : catalog().get(d.origin);
        if (origin == null || disabledWorld(player)) {
            return List.of();
        }
        List<Origin.Passive> out = new ArrayList<>();
        for (Origin.Passive p : origin.passives()) {
            if (p.type() == type && d.level() >= p.fromLevel() && holds(player, p.condition())) {
                out.add(p);
            }
        }
        return out;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        double factor = 1;
        for (Origin.Passive p : passives(player, Origin.PassiveType.DAMAGE_TAKEN)) {
            if (p.causes().isEmpty() || p.causes().contains(event.getCause())) {
                factor *= p.value();
            }
        }
        if (factor != 1) {
            if (factor <= 0) {
                event.setCancelled(true);
            } else {
                event.setDamage(event.getDamage() * factor);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        Player attacker = event.getDamager() instanceof Player p ? p
                : event.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player s ? s : null;
        if (attacker == null || attacker.equals(event.getEntity())) {
            return;
        }
        String target = event.getEntity().getType().name();
        double factor = 1;
        for (Origin.Passive p : passives(attacker, Origin.PassiveType.DAMAGE_DEALT)) {
            if (p.targets().matches(target)) {
                factor *= p.value();
            }
        }
        if (factor != 1) {
            event.setDamage(event.getDamage() * factor);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLifesteal(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !(event.getEntity() instanceof LivingEntity)) {
            return;
        }
        double percent = 0;
        for (Origin.Passive p : passives(attacker, Origin.PassiveType.LIFESTEAL)) {
            percent += p.value();
        }
        if (percent <= 0) {
            return;
        }
        AttributeInstance max = attacker.getAttribute(Attribute.MAX_HEALTH);
        double heal = event.getFinalDamage() * percent / 100.0;
        attacker.setHealth(Math.min(max == null ? 20 : max.getValue(), attacker.getHealth() + heal));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExhaustion(EntityExhaustionEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        double factor = 1;
        for (Origin.Passive p : passives(player, Origin.PassiveType.HUNGER)) {
            factor *= p.value();
        }
        if (factor != 1) {
            event.setExhaustion((float) (event.getExhaustion() * factor));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        String item = event.getItem().getType().name();
        for (Origin.Passive p : passives(event.getPlayer(), Origin.PassiveType.FORBIDDEN_FOOD)) {
            if (p.targets().matches(item)) {
                event.setCancelled(true);
                Origin o = origin(event.getPlayer().getUniqueId());
                plugin.messages().send(event.getPlayer(), "passive.forbidden-food", Placeholders.create().parsed("origin", o.name()));
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onExp(PlayerExpChangeEvent event) {
        if (event.getAmount() <= 0) {
            return;
        }
        double factor = 1;
        for (Origin.Passive p : passives(event.getPlayer(), Origin.PassiveType.EXPERIENCE)) {
            factor *= p.value();
        }
        if (factor != 1) {
            event.setAmount((int) Math.round(event.getAmount() * factor));
        }
    }

    // ------------------------------------------------------------------ levels

    @EventHandler(priority = EventPriority.MONITOR)
    public void onProgress(NexusProgressEvent event) {
        Player player = event.player();
        PlayerOrigin d = cache.get(player.getUniqueId());
        Origin origin = d == null ? null : catalog().get(d.origin);
        if (origin == null || disabledWorld(player)
                || (player.getGameMode() == GameMode.CREATIVE && !cfg().getBoolean("levels.count-creative", false))) {
            return;
        }
        double xp = 0;
        for (ProgressSource s : origin.sources()) {
            xp += s.value("xp") * s.matches(event);
        }
        if (xp > 0) {
            addXp(player, origin, xp * Math.max(0, cfg().getDouble("levels.xp-multiplier", 1)));
        }
    }

    public boolean addXp(Player player, Origin origin, double xp) {
        PlayerOrigin d = cache.get(player.getUniqueId());
        if (d == null || xp <= 0 || !origin.id().equals(d.origin)) {
            return false;
        }
        PlayerOrigin.Progress p = d.current();
        p.total += xp;
        p.dirty = true;
        if (p.level >= origin.maxLevel()) {
            p.xp = 0;
            return true;
        }
        p.xp += xp;
        boolean up = false;
        while (p.level < origin.maxLevel() && p.xp >= origin.xpFor(p.level)) {
            p.xp -= origin.xpFor(p.level);
            p.level++;
            up = true;
            levelUp(player, origin, p.level);
        }
        if (p.level >= origin.maxLevel()) {
            p.xp = 0;
        }
        if (up) {
            apply(player);
        }
        return true;
    }

    private void levelUp(Player player, Origin origin, int level) {
        Placeholders ph = placeholders(origin, level).add("player", player.getName());
        plugin.messages().send(player, "level-up.message", ph);
        for (Origin.Ability a : origin.abilities()) {
            if (a.unlockLevel() == level) {
                plugin.messages().send(player, "level-up.ability-unlocked", ph.parsed("ability", a.name()));
            }
        }
        for (LevelRewards.Entry r : origin.rewards().at(level)) {
            r.bundle().give(nexus, player, RewardBundle.Overflow.DROP, ph);
        }
        plugin.getServer().getPluginManager().callEvent(new OriginLevelUpEvent(player, origin.id(), level));
    }

    public boolean setLevel(Player player, int level) {
        PlayerOrigin d = cache.get(player.getUniqueId());
        Origin origin = d == null ? null : catalog().get(d.origin);
        if (origin == null) {
            return false;
        }
        PlayerOrigin.Progress p = d.current();
        p.level = Math.max(1, Math.min(origin.maxLevel(), level));
        p.xp = 0;
        p.dirty = true;
        apply(player);
        return true;
    }

    // ------------------------------------------------------------------ abilities

    public enum AbilityResult { OK, NO_ORIGIN, UNKNOWN, LOCKED, COOLDOWN, DISABLED, FAILED, CANCELLED }

    private static String cooldownKey(Origin.Ability a) {
        return "nexusorigins:ability:" + a.id();
    }

    public long abilityCooldown(Player player, Origin.Ability a) {
        return nexus.cooldowns().remaining(player.getUniqueId(), cooldownKey(a));
    }

    /** A text progress bar of the ability's cooldown: full when ready, empty right after use. */
    public String cooldownBar(Player player, Origin.Ability a) {
        int length = Math.max(4, cfg().getInt("abilities.cooldown-ui.bar-length", 10));
        double fraction = 1.0;
        long total = a.cooldownSeconds() * 1000L;
        if (total > 0) {
            fraction = 1.0 - Math.min(1.0, abilityCooldown(player, a) / (double) total);
        }
        int filled = (int) Math.round(fraction * length);
        String full = cfg().getString("abilities.cooldown-ui.filled", "<#5CE1A0>|");
        String empty = cfg().getString("abilities.cooldown-ui.empty", "<dark_gray>|");
        return full.repeat(filled) + empty.repeat(length - filled);
    }

    /** Tells the player (action bar and sound) when the ability can be used again. */
    private void announceReady(Player player, Origin.Ability a) {
        if (!cfg().getBoolean("abilities.cooldown-ui.ready-notice", true) || a.cooldownSeconds() <= 0) {
            return;
        }
        UUID uuid = player.getUniqueId();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Player online = plugin.getServer().getPlayer(uuid);
            if (online == null || !online.isOnline() || abilityCooldown(online, a) > 0) {
                return;
            }
            Origin current = origin(uuid);
            if (current == null || current.ability(a.id()) == null) {
                return;
            }
            plugin.messages().send(online, "ability.ready", Placeholders.create().parsed("ability", a.name()));
            nexus.sounds().play(online, "success");
        }, a.cooldownSeconds() * 20L + 2L);
    }

    public AbilityResult useAbility(Player player, String abilityId) {
        Origin origin = origin(player.getUniqueId());
        if (origin == null) {
            return AbilityResult.NO_ORIGIN;
        }
        Origin.Ability a = abilityId == null ? firstReady(player, origin) : origin.ability(abilityId);
        if (a == null) {
            return abilityId == null && !origin.abilities().isEmpty() ? AbilityResult.COOLDOWN : AbilityResult.UNKNOWN;
        }
        PlayerOrigin d = cache.get(player.getUniqueId());
        Placeholders ph = Placeholders.create().parsed("ability", a.name()).add("level", a.unlockLevel());
        if (d.level() < a.unlockLevel()) {
            plugin.messages().send(player, "ability.locked", ph);
            return AbilityResult.LOCKED;
        }
        if (disabledWorld(player) || cfg().getStringList("abilities.disabled-worlds").contains(player.getWorld().getName())) {
            plugin.messages().send(player, "ability.disabled-world");
            return AbilityResult.DISABLED;
        }
        long cd = abilityCooldown(player, a);
        if (cd > 0) {
            plugin.messages().send(player, "ability.cooldown", ph.add("time", nexus.time().formatMillis(cd)));
            return AbilityResult.COOLDOWN;
        }
        OriginAbilityEvent event = new OriginAbilityEvent(player, origin.id(), a.id());
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return AbilityResult.CANCELLED;
        }
        if (!a.action().run(player, null)) {
            plugin.messages().send(player, "ability.failed", ph);
            return AbilityResult.FAILED;
        }
        if (a.cooldownSeconds() > 0 && !nexus.permissions().has(player, "nexusorigins.bypass.ability-cooldown")) {
            nexus.cooldowns().set(player.getUniqueId(), cooldownKey(a), a.cooldownSeconds() * 1000L);
            announceReady(player, a);
        }
        PlayerOrigin.Progress p = d.current();
        p.abilityUses++;
        p.dirty = true;
        plugin.messages().send(player, "ability.used", ph);
        return AbilityResult.OK;
    }

    /** The first unlocked ability that is ready, else the first unlocked one (so the cooldown message shows). */
    private Origin.Ability firstReady(Player player, Origin origin) {
        int level = cache.get(player.getUniqueId()).level();
        Origin.Ability fallback = null;
        for (Origin.Ability a : origin.abilities()) {
            if (level < a.unlockLevel()) {
                continue;
            }
            if (abilityCooldown(player, a) == 0) {
                return a;
            }
            if (fallback == null) {
                fallback = a;
            }
        }
        return fallback;
    }

    /** The ability key: swap hands (F) while sneaking, by default. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        String trigger = cfg().getString("abilities.trigger", "sneak-swap").toLowerCase(Locale.ROOT);
        Player player = event.getPlayer();
        boolean fire = switch (trigger) {
            case "swap" -> true;
            case "sneak-swap" -> player.isSneaking();
            default -> false;
        };
        if (!fire || origin(player.getUniqueId()) == null || origin(player.getUniqueId()).abilities().isEmpty()) {
            return;
        }
        event.setCancelled(true);
        useAbility(player, null);
    }

    // ------------------------------------------------------------------ reading

    public Placeholders placeholders(Origin origin, int level) {
        return Placeholders.create().parsed("origin", origin.name()).add("origin_id", origin.id()).add("level", level)
                .add("max_level", origin.maxLevel()).parsed("impact", origin.impact());
    }

    public String percent(Origin origin, PlayerOrigin.Progress p) {
        if (p == null) {
            return "0";
        }
        if (p.level >= origin.maxLevel()) {
            return "100";
        }
        return String.valueOf((int) Math.floor(100.0 * p.xp / origin.xpFor(p.level)));
    }

    public static String format(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** Members per origin among online players (live count for menus). */
    public int onlineMembers(String origin) {
        int n = 0;
        for (PlayerOrigin d : cache.values()) {
            if (origin.equals(d.origin)) {
                n++;
            }
        }
        return n;
    }

    /** On disable: removes attribute modifiers and origin effects from online players. */
    public void shutdown() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            removeAttributes(p);
            clearEffects(p, origin(p.getUniqueId()));
        }
    }
}
