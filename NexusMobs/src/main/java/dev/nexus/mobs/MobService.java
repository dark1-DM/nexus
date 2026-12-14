package dev.nexus.mobs;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.loot.LootService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Creates custom mobs, keeps track of the living ones (caps) and who damaged them, and hands out rewards when they die.
 * Everything except the database writes runs on the main thread.
 */
public final class MobService implements Listener {

    public enum Status { OK, UNKNOWN, CAP_GLOBAL, CAP_DEFINITION, CAP_CHUNK, REFUSED }

    public record SpawnResult(Status status, LivingEntity entity) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MobStore store;
    private final LongSupplier clock;
    private volatile MobSettings settings;
    private volatile Map<String, MobDefinition> defs = Map.of();
    private final Map<String, MobDefinition> extra = new ConcurrentHashMap<>();
    private volatile Map<String, MobDefinition> configured = Map.of();
    private final NamespacedKey defKey;
    private final Map<UUID, TrackedMob> tracked = new ConcurrentHashMap<>();
    private LootService loot;
    private int killsHandled;

    public MobService(Plugin plugin, NexusAPI nexus, MobStore store, MobSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.settings = settings;
        this.clock = clock;
        this.defKey = new NamespacedKey(plugin, "def");
    }

    public void lootService(LootService loot) {
        this.loot = loot;
    }

    public MobSettings settings() {
        return settings;
    }

    public void update(MobSettings s, Map<String, MobDefinition> d) {
        this.settings = s;
        this.configured = Map.copyOf(d);
        this.defs = merged();
        // mobs already alive keep working with their new definition, or stay as plain mobs when it was removed
        for (var e : List.copyOf(tracked.entrySet())) {
            MobDefinition fresh = defs.get(e.getValue().def().id());
            if (fresh == null) {
                tracked.remove(e.getKey());
            } else if (fresh != e.getValue().def()) {
                TrackedMob old = e.getValue();
                TrackedMob nt = new TrackedMob(old.entity(), fresh, old.spawnedAt(), old.source(), old.spawnerId());
                nt.damage().putAll(old.damage());
                tracked.put(e.getKey(), nt);
            }
        }
    }

    private Map<String, MobDefinition> merged() {
        Map<String, MobDefinition> all = new java.util.LinkedHashMap<>(extra);
        all.putAll(configured); // a definition in mobs.yml wins over one added by another plugin
        return Map.copyOf(all);
    }

    /**
     * Adds a definition that lives outside mobs.yml (NexusBosses keeps its bosses and their adds in its own file). It survives
     * reloads of mobs.yml; call {@link #unregisterExtra} when the owner shuts down.
     */
    public void registerExtra(MobDefinition def) {
        extra.put(def.id(), def);
        defs = merged();
    }

    public void unregisterExtra(String id) {
        extra.remove(id);
        defs = merged();
    }

    public Map<String, MobDefinition> definitions() {
        return defs;
    }

    public Optional<MobDefinition> definition(String id) {
        return Optional.ofNullable(defs.get(id.toLowerCase(Locale.ROOT)));
    }

    public int alive() {
        return tracked.size();
    }

    public int alive(String defId) {
        int n = 0;
        for (TrackedMob t : tracked.values()) {
            if (t.def().id().equals(defId)) {
                n++;
            }
        }
        return n;
    }

    public int aliveOfSpawner(String spawnerId) {
        int n = 0;
        for (TrackedMob t : tracked.values()) {
            if (spawnerId.equals(t.spawnerId())) {
                n++;
            }
        }
        return n;
    }

    public Optional<TrackedMob> tracked(Entity e) {
        return Optional.ofNullable(tracked.get(e.getUniqueId()));
    }

    public List<TrackedMob> all() {
        return new ArrayList<>(tracked.values());
    }

    public int killsHandled() {
        return killsHandled;
    }

    /** The definition id stored on an entity, even if it is not tracked right now. */
    public Optional<String> defIdOf(Entity e) {
        return Optional.ofNullable(e.getPersistentDataContainer().get(defKey, PersistentDataType.STRING));
    }

    // ------------------------------------------------------------------ spawning

    public SpawnResult spawn(String defId, Location loc, TrackedMob.Source source, String spawnerId) {
        MobDefinition def = defs.get(defId.toLowerCase(Locale.ROOT));
        if (def == null) {
            return new SpawnResult(Status.UNKNOWN, null);
        }
        return spawn(def, loc, source, spawnerId);
    }

    public SpawnResult spawn(MobDefinition def, Location loc, TrackedMob.Source source, String spawnerId) {
        if (tracked.size() >= settings.maxAlive()) {
            return new SpawnResult(Status.CAP_GLOBAL, null);
        }
        if (def.maxAlive() > 0 && alive(def.id()) >= def.maxAlive()) {
            return new SpawnResult(Status.CAP_DEFINITION, null);
        }
        if (loc.getWorld() == null) {
            return new SpawnResult(Status.REFUSED, null);
        }
        int inChunk = 0;
        for (Entity e : loc.getChunk().getEntities()) {
            if (tracked.containsKey(e.getUniqueId())) {
                inChunk++;
            }
        }
        if (inChunk >= settings.maxPerChunk()) {
            return new SpawnResult(Status.CAP_CHUNK, null);
        }
        Class<? extends Entity> cls = def.type().getEntityClass();
        try {
            Entity spawned = loc.getWorld().spawn(loc, cls, e -> prepare((Mob) e, def, source));
            if (!(spawned instanceof Mob mob) || !spawned.isValid()) {
                return new SpawnResult(Status.REFUSED, null); // another plugin cancelled the spawn
            }
            tracked.put(mob.getUniqueId(), new TrackedMob(mob.getUniqueId(), def, clock.getAsLong(), source, spawnerId));
            Bukkit.getPluginManager().callEvent(new MobSpawnedEvent(def, mob, source));
            return new SpawnResult(Status.OK, mob);
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "Could not spawn " + def.id() + ": " + ex, ex);
            return new SpawnResult(Status.REFUSED, null);
        }
    }

    private void prepare(Mob mob, MobDefinition def, TrackedMob.Source source) {
        mob.getPersistentDataContainer().set(defKey, PersistentDataType.STRING, def.id());
        attribute(mob, Attribute.MAX_HEALTH, def.health());
        if (def.health() != null) {
            mob.setHealth(Math.max(1, Math.min(def.health(), mob.getAttribute(Attribute.MAX_HEALTH).getValue())));
        }
        attribute(mob, Attribute.ATTACK_DAMAGE, def.damage());
        attribute(mob, Attribute.MOVEMENT_SPEED, def.speed());
        attribute(mob, Attribute.ARMOR, def.armor());
        attribute(mob, Attribute.FOLLOW_RANGE, def.followRange());
        attribute(mob, Attribute.KNOCKBACK_RESISTANCE, def.knockbackResistance());
        attribute(mob, Attribute.SCALE, def.scale());
        mob.customName(TextFormatter.parse(def.display()));
        mob.setCustomNameVisible(def.nameVisible());
        mob.setGlowing(def.glowing());
        mob.setSilent(def.silent());
        if (mob instanceof org.bukkit.entity.Ageable a && def.baby()) {
            a.setBaby();
        }
        var eq = mob.getEquipment();
        if (eq != null) {
            for (var e : def.equipment().entrySet()) {
                eq.setItem(e.getKey(), new ItemStack(e.getValue()));
                eq.setDropChance(e.getKey(), 0f);
            }
        }
        // admin placed mobs stay; the rest may despawn when nobody is near so caps do not fill up with forgotten mobs
        boolean keep = source == TrackedMob.Source.COMMAND || source == TrackedMob.Source.API;
        try {
            mob.setRemoveWhenFarAway(!keep);
            mob.setPersistent(keep);
        } catch (RuntimeException e) {
            // only the test server lacks these; a real server always has them
            plugin.getLogger().log(Level.FINE, "Persistence flags not supported here: " + e);
        }
    }

    private static void attribute(Mob mob, Attribute a, Double value) {
        if (value == null) {
            return;
        }
        AttributeInstance inst = mob.getAttribute(a);
        if (inst != null) {
            inst.setBaseValue(value);
        }
    }

    /** Removes a tracked mob without drops. Returns how many were removed. */
    public int remove(java.util.function.Predicate<TrackedMob> which) {
        int n = 0;
        for (TrackedMob t : all()) {
            if (which.test(t)) {
                Entity e = Bukkit.getEntity(t.entity());
                tracked.remove(t.entity());
                if (e != null) {
                    e.remove();
                }
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ tracking

    @EventHandler
    public void onLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            adopt(e);
        }
    }

    /** Starts tracking an entity that carries our tag (after a restart or chunk load). */
    public boolean adopt(Entity e) {
        if (tracked.containsKey(e.getUniqueId()) || !(e instanceof Mob)) {
            return false;
        }
        Optional<String> id = defIdOf(e);
        if (id.isEmpty()) {
            return false;
        }
        MobDefinition def = defs.get(id.get());
        if (def == null) {
            return false;
        }
        tracked.put(e.getUniqueId(), new TrackedMob(e.getUniqueId(), def, clock.getAsLong(), TrackedMob.Source.RESTORED, null));
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRemove(EntityRemoveEvent event) {
        tracked.remove(event.getEntity().getUniqueId());
    }

    /** Drops entries whose entity is gone (a safety net; the events above do the real work). */
    public int prune() {
        int n = 0;
        for (TrackedMob t : all()) {
            Entity e = Bukkit.getEntity(t.entity());
            if (e == null || !e.isValid()) {
                tracked.remove(t.entity());
                n++;
            }
        }
        return n;
    }

    /** Removes mobs older than their despawn-minutes when no player is near. */
    public int sweepOld() {
        long now = clock.getAsLong();
        int n = 0;
        for (TrackedMob t : all()) {
            int minutes = t.def().despawnMinutes();
            if (minutes <= 0 || now - t.spawnedAt() < minutes * 60_000L) {
                continue;
            }
            Entity e = Bukkit.getEntity(t.entity());
            if (e == null) {
                continue;
            }
            boolean watched = e.getWorld().getPlayers().stream().anyMatch(p -> p.getLocation().distanceSquared(e.getLocation()) < 48 * 48);
            if (!watched) {
                tracked.remove(t.entity());
                e.remove();
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ damage ledger and hit effects

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        TrackedMob mob = tracked.get(victim.getUniqueId());
        if (mob != null && victim instanceof LivingEntity living) {
            Player attacker = playerOf(event.getDamager());
            if (attacker != null) {
                double dealt = Math.min(event.getFinalDamage(), Math.max(0, living.getHealth()));
                mob.damage().merge(attacker.getUniqueId(), dealt, Double::sum);
            }
        }
        TrackedMob hitter = tracked.get(event.getDamager().getUniqueId());
        if (hitter != null && victim instanceof Player target) {
            for (MobDefinition.OnHit h : hitter.def().onHit()) {
                target.addPotionEffect(new PotionEffect(h.effect(), h.seconds() * 20, h.amplifier()));
            }
        }
    }

    private static Player playerOf(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    // ------------------------------------------------------------------ death

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent event) {
        TrackedMob mob = tracked.remove(event.getEntity().getUniqueId());
        if (mob == null) {
            return;
        }
        MobDefinition def = mob.def();
        LivingEntity entity = event.getEntity();
        if (!def.vanillaDrops()) {
            event.getDrops().clear();
        }
        event.setDroppedExp(def.xp());
        Player killer = entity.getKiller();
        List<Player> participants = participants(mob, entity, killer);
        killsHandled++;
        if (!participants.isEmpty()) {
            if (!def.lootTable().isBlank() && loot != null) {
                try {
                    loot.distribute(def.lootTable(), participants, mob.damage());
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.WARNING, "Loot for " + def.id() + " failed: " + e);
                }
            }
            Location at = entity.getLocation();
            for (Player p : participants) {
                if (settings.awardProgress()) {
                    dev.nexus.core.progress.CustomProgress.fire(p, "mobs.kill." + def.id(), 1, at);
                }
                UUID id = p.getUniqueId();
                String w = at.getWorld().getName();
                int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        store.recordKill(def.id(), id, w, x, y, z, clock.getAsLong());
                    } catch (SQLException e) {
                        plugin.getLogger().log(Level.WARNING, "Could not record a kill: " + e.getMessage());
                    }
                });
            }
        }
        Bukkit.getPluginManager().callEvent(new MobKilledEvent(def, entity, killer, participants, Map.copyOf(mob.damage())));
    }

    /** Players who share the reward: those with enough of the damage and close enough, most damage first. The killer is the fallback. */
    private List<Player> participants(TrackedMob mob, LivingEntity entity, Player killer) {
        double total = mob.damage().values().stream().mapToDouble(Double::doubleValue).sum();
        double range = settings.rewardRange();
        List<Player> out = new ArrayList<>();
        mob.damage().entrySet().stream().sorted(Map.Entry.<UUID, Double>comparingByValue().reversed()).forEach(e -> {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !p.isOnline() || !p.getWorld().equals(entity.getWorld())) {
                return;
            }
            if (total > 0 && e.getValue() / total < settings.minDamageShare()) {
                return;
            }
            if (p.getLocation().distanceSquared(entity.getLocation()) > range * range) {
                return;
            }
            out.add(p);
        });
        if (out.isEmpty() && killer != null && killer.getWorld().equals(entity.getWorld())) {
            out.add(killer);
        }
        return out;
    }

    public MobStore store() {
        return store;
    }

    public NexusAPI nexus() {
        return nexus;
    }
}
