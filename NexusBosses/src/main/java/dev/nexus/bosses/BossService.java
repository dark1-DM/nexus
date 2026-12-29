package dev.nexus.bosses;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.loot.LootResult;
import dev.nexus.loot.LootService;
import dev.nexus.mobs.MobKilledEvent;
import dev.nexus.mobs.MobService;
import dev.nexus.mobs.TrackedMob;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Runs the boss fights: spawning on top of NexusMobs, phases and abilities, the arena rules, the ranking at death, the one-time reward
 * claims and the respawn timers of world bosses. Everything but the database writes runs on the main thread.
 */
public final class BossService implements Listener {

    public enum Status { OK, UNKNOWN, ALREADY_ALIVE, LIMIT, REFUSED, NO_WORLD }

    public record SpawnResult(Status status, String key, LivingEntity entity) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    private static final double LEDGER_FLOOR = 0.0001;

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final BossStore store;
    private final MobService mobs;
    private final LootService loot;
    private final LongSupplier clock;
    private final Random random;
    private final MessageBundle messages;
    private volatile BossSettings settings;
    private volatile Map<String, BossDefinition> defs = Map.of();
    private volatile Announcer announcer = Announcer.NONE;
    private volatile Function<UUID, UUID> partyLookup = id -> null;
    private final Map<String, BossFight> fights = new ConcurrentHashMap<>();
    private final Map<UUID, String> byEntity = new ConcurrentHashMap<>();
    private final Map<String, BossStore.State> states = new ConcurrentHashMap<>();
    private final Map<String, BossStore.Kill> lastKills = new ConcurrentHashMap<>();
    private final Set<String> failedFights = new HashSet<>();
    private final NamespacedKey keyTag;
    private final NamespacedKey idTag;
    private final NamespacedKey healthTag;
    private final NamespacedKey damageTag;
    private final Abilities abilities;
    private int kills;
    private int rewardsGiven;
    private int leechRefused;

    public BossService(Plugin plugin, NexusAPI nexus, BossStore store, MobService mobs, LootService loot, MessageBundle messages,
                       BossSettings settings, LongSupplier clock, Random random) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.mobs = mobs;
        this.loot = loot;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
        this.random = random;
        this.keyTag = new NamespacedKey(plugin, "boss-key");
        this.idTag = new NamespacedKey(plugin, "boss-id");
        this.healthTag = new NamespacedKey(plugin, "boss-health");
        this.damageTag = new NamespacedKey(plugin, "boss-damage");
        this.abilities = new Abilities(mobs, random, settings.maxZones());
    }

    // ------------------------------------------------------------------ configuration

    public BossSettings settings() {
        return settings;
    }

    public void announcer(Announcer announcer) {
        this.announcer = announcer;
    }

    /** Lets NexusParty (or anything else) tell which players belong together. Returns an id of the group, or null. */
    public void partyLookup(Function<UUID, UUID> lookup) {
        this.partyLookup = lookup;
    }

    public void update(BossSettings s, Map<String, BossDefinition> fresh) {
        this.settings = s;
        for (BossDefinition old : defs.values()) {
            if (!fresh.containsKey(old.id())) {
                mobs.unregisterExtra(old.mob().id());
                old.adds().values().forEach(a -> mobs.unregisterExtra(a.id()));
            }
        }
        for (BossDefinition d : fresh.values()) {
            mobs.registerExtra(d.mob());
            d.adds().values().forEach(mobs::registerExtra);
        }
        this.defs = Map.copyOf(fresh);
    }

    public Map<String, BossDefinition> definitions() {
        return defs;
    }

    public Optional<BossDefinition> definition(String id) {
        return Optional.ofNullable(defs.get(id.toLowerCase(Locale.ROOT)));
    }

    public BossStore store() {
        return store;
    }

    public Optional<BossFight> fight(String key) {
        return Optional.ofNullable(fights.get(key));
    }

    public Optional<BossFight> fightOf(Entity e) {
        String key = byEntity.get(e.getUniqueId());
        return key == null ? Optional.empty() : Optional.ofNullable(fights.get(key));
    }

    public List<BossFight> fights() {
        return new ArrayList<>(fights.values());
    }

    public Optional<BossStore.State> state(String key) {
        return Optional.ofNullable(states.get(key));
    }

    public Optional<BossStore.Kill> lastKill(String bossId) {
        return Optional.ofNullable(lastKills.get(bossId));
    }

    public int killsHandled() {
        return kills;
    }

    public int rewardsGiven() {
        return rewardsGiven;
    }

    public int refusedForLeeching() {
        return leechRefused;
    }

    // ------------------------------------------------------------------ start up

    /** Reads the saved state, creates rows for world bosses that have a spawn point, and picks up bosses already standing in loaded chunks. */
    public void load() throws SQLException {
        for (BossStore.State s : store.loadStates()) {
            states.put(s.key(), s);
        }
        long now = clock.getAsLong();
        for (BossDefinition d : defs.values()) {
            if (d.spawn().enabled() && !states.containsKey(d.id())) {
                saveState(new BossStore.State(d.id(), d.id(), BossStore.State.WAITING, now + 5000, "", d.spawn().world(), d.spawn().x(), d.spawn().y(),
                        d.spawn().z(), 0, ""));
            }
            try {
                store.lastKill(d.id()).ifPresent(k -> lastKills.put(d.id(), k));
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not read the last kill of " + d.id() + ": " + e.getMessage());
            }
        }
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                adopt(e);
            }
        }
    }

    private void saveState(BossStore.State s) {
        states.put(s.key(), s);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                store.saveState(s);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not save the state of boss " + s.key() + ": " + e.getMessage());
            }
        });
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            adopt(e);
        }
    }

    /**
     * Picks up a boss entity found in the world (after a restart or when its chunk loads again). A second entity for a boss that is
     * already standing is removed; so is an instance boss, because its instance did not survive the restart, and so is an entity the
     * stored state no longer points to (the boss died or was replaced after that entity was last saved).
     */
    boolean adopt(Entity e) {
        PersistentDataTypeCheck check = PersistentDataTypeCheck.of(e, keyTag, idTag);
        if (check == null || !(e instanceof LivingEntity living)) {
            return false;
        }
        BossDefinition def = defs.get(check.bossId());
        if (def == null || check.key().contains("@")) {
            living.remove();
            return false;
        }
        BossFight existing = fights.get(check.key());
        if (existing != null) {
            if (!existing.entity.equals(e.getUniqueId())) {
                living.remove();
            }
            return false;
        }
        BossStore.State st = states.get(check.key());
        if (st != null && !(BossStore.State.ALIVE.equals(st.status()) && e.getUniqueId().toString().equals(st.entity()))) {
            // The database knows a newer state than this entity: the boss was killed or replaced after the chunk was last saved
            // (a crash keeps the old entity on disk). Bringing it back would raise a boss that was already defeated.
            living.remove();
            return false;
        }
        double hs = orOne(e.getPersistentDataContainer().get(healthTag, PersistentDataType.DOUBLE));
        double ds = orOne(e.getPersistentDataContainer().get(damageTag, PersistentDataType.DOUBLE));
        long started = st != null && st.spawnedAt() > 0 ? st.spawnedAt() : clock.getAsLong();
        Location home = st != null && Bukkit.getWorld(st.world()) != null ? new Location(Bukkit.getWorld(st.world()), st.x(), st.y(), st.z()) : e.getLocation();
        BossFight f = new BossFight(def, check.key(), null, e.getUniqueId(), started, home, hs, ds);
        if (st != null) {
            Map<UUID, Double> dmg = new HashMap<>();
            Map<UUID, Long> pres = new HashMap<>();
            BossFight.decode(st.ledger(), dmg, pres);
            f.restored.putAll(dmg);
            f.presenceMs.putAll(pres);
        }
        f.phase = phaseFor(f, living, clock.getAsLong());
        f.enraged = def.enrageAfterSeconds() > 0 && clock.getAsLong() - started >= def.enrageAfterSeconds() * 1000L;
        fights.put(f.key, f);
        byEntity.put(f.entity, f.key);
        if (st == null || !BossStore.State.ALIVE.equals(st.status()) || !f.entity.toString().equals(st.entity())) {
            saveState(new BossStore.State(f.key, def.id(), BossStore.State.ALIVE, 0, f.entity.toString(), e.getWorld().getName(), home.getX(), home.getY(),
                    home.getZ(), started, BossFight.encode(f.restored, f.presenceMs)));
        }
        return true;
    }

    private static double orOne(Double d) {
        return d == null || d <= 0 ? 1.0 : d;
    }

    /** What the PDC of an entity says about the boss it is. */
    private record PersistentDataTypeCheck(String key, String bossId) {
        static PersistentDataTypeCheck of(Entity e, NamespacedKey keyTag, NamespacedKey idTag) {
            var pdc = e.getPersistentDataContainer();
            String key = pdc.get(keyTag, PersistentDataType.STRING);
            String id = pdc.get(idTag, PersistentDataType.STRING);
            return key == null || id == null ? null : new PersistentDataTypeCheck(key, id);
        }
    }

    // ------------------------------------------------------------------ spawning

    public SpawnResult spawn(String bossId, Location at) {
        return spawn(bossId, at, null, 1.0, 1.0);
    }

    /**
     * Spawns a boss. {@code instanceKey} marks a boss that belongs to a dungeon run (its key is {@code <id>@<instanceKey>}, it never
     * respawns and is not saved); null makes it the world boss of that id. The two scales multiply the boss's health and its ability damage.
     */
    public SpawnResult spawn(String bossId, Location at, String instanceKey, double healthScale, double damageScale) {
        BossDefinition def = defs.get(bossId.toLowerCase(Locale.ROOT));
        if (def == null) {
            return new SpawnResult(Status.UNKNOWN, null, null);
        }
        if (at == null || at.getWorld() == null) {
            return new SpawnResult(Status.NO_WORLD, null, null);
        }
        String key = instanceKey == null ? def.id() : def.id() + "@" + instanceKey;
        if (fights.containsKey(key)) {
            return new SpawnResult(Status.ALREADY_ALIVE, key, null);
        }
        if (fights.size() >= settings.maxFights()) {
            return new SpawnResult(Status.LIMIT, key, null);
        }
        MobService.SpawnResult r = mobs.spawn(def.mob(), at, TrackedMob.Source.API, null);
        if (!r.ok()) {
            return new SpawnResult(Status.REFUSED, key, null);
        }
        LivingEntity boss = r.entity();
        double hs = Math.max(0.1, healthScale);
        double ds = Math.max(0.1, damageScale);
        AttributeInstance max = boss.getAttribute(Attribute.MAX_HEALTH);
        if (max != null && hs != 1.0) {
            max.setBaseValue(max.getBaseValue() * hs);
            boss.setHealth(max.getValue());
        }
        var pdc = boss.getPersistentDataContainer();
        pdc.set(keyTag, PersistentDataType.STRING, key);
        pdc.set(idTag, PersistentDataType.STRING, def.id());
        pdc.set(healthTag, PersistentDataType.DOUBLE, hs);
        pdc.set(damageTag, PersistentDataType.DOUBLE, ds);
        long now = clock.getAsLong();
        BossFight f = new BossFight(def, key, instanceKey, boss.getUniqueId(), now, at.clone(), hs, ds);
        fights.put(key, f);
        byEntity.put(f.entity, key);
        if (instanceKey == null) {
            saveState(new BossStore.State(key, def.id(), BossStore.State.ALIVE, 0, f.entity.toString(), at.getWorld().getName(), at.getX(), at.getY(), at.getZ(), now, ""));
        }
        enterPhase(f, boss, 0, false);
        Bukkit.getPluginManager().callEvent(new BossSpawnedEvent(def, key, instanceKey, boss));
        if (instanceKey == null) {
            announcer.spawned(def, at.getWorld().getName() + " " + at.getBlockX() + ", " + at.getBlockY() + ", " + at.getBlockZ());
        }
        return new SpawnResult(Status.OK, key, boss);
    }

    /** Sets the respawn timer of a world boss. With 0 minutes it comes back on the next check. False when the boss has no spawn point. */
    public boolean schedule(String bossId, int minutes) {
        BossDefinition def = defs.get(bossId.toLowerCase(Locale.ROOT));
        if (def == null || fights.containsKey(def.id())) {
            return false;
        }
        BossStore.State old = states.get(def.id());
        boolean hasPoint = old != null && !old.world().isBlank() || def.spawn().enabled() || !def.spawn().world().isBlank();
        if (!hasPoint) {
            return false;
        }
        BossDefinition.Spawn sp = def.spawn();
        String world = old != null && !old.world().isBlank() ? old.world() : sp.world();
        double x = old != null && !old.world().isBlank() ? old.x() : sp.x();
        double y = old != null && !old.world().isBlank() ? old.y() : sp.y();
        double z = old != null && !old.world().isBlank() ? old.z() : sp.z();
        saveState(new BossStore.State(def.id(), def.id(), BossStore.State.WAITING, clock.getAsLong() + Math.max(0, minutes) * 60_000L, "", world, x, y, z, 0, ""));
        return true;
    }

    /** Moves the spawn point of a world boss to where the admin stands. */
    public void setSpawnPoint(String bossId, Location at) {
        BossDefinition def = defs.get(bossId.toLowerCase(Locale.ROOT));
        if (def == null) {
            return;
        }
        BossStore.State old = states.get(def.id());
        long next = old == null ? clock.getAsLong() + 60_000 : old.nextSpawn();
        BossFight live = fights.get(def.id());
        saveState(new BossStore.State(def.id(), def.id(), live != null ? BossStore.State.ALIVE : BossStore.State.WAITING, next,
                live != null ? live.entity.toString() : "", at.getWorld().getName(), at.getX(), at.getY(), at.getZ(), live != null ? live.startedAt : 0,
                old == null ? "" : old.ledger()));
    }

    /** Removes a living boss without a kill: no ranking, no rewards. World bosses go back to waiting. */
    public boolean cancel(String key, int respawnMinutes) {
        BossFight f = fights.get(key);
        if (f == null) {
            return false;
        }
        Entity e = Bukkit.getEntity(f.entity);
        finish(f);
        mobs.remove(t -> t.entity().equals(f.entity));
        if (e != null) {
            e.remove();
        }
        if (f.instanceKey == null) {
            BossStore.State old = states.get(key);
            saveState(new BossStore.State(key, f.def.id(), BossStore.State.WAITING, clock.getAsLong() + respawnMinutes * 60_000L, "",
                    old == null ? f.home.getWorld().getName() : old.world(), f.home.getX(), f.home.getY(), f.home.getZ(), 0, ""));
        }
        return true;
    }

    // ------------------------------------------------------------------ the fight tick

    /** Called every {@code fight.tick-ticks}. One broken fight never stops the others. */
    public void tick() {
        long now = clock.getAsLong();
        for (BossFight f : List.copyOf(fights.values())) {
            try {
                tickFight(f, now);
            } catch (RuntimeException e) {
                if (failedFights.add(f.key)) {
                    plugin.getLogger().log(Level.WARNING, "Boss " + f.key + " failed during its tick: " + e, e);
                }
            }
        }
    }

    private void tickFight(BossFight f, long now) {
        long dt = Math.max(0, now - f.lastTick);
        f.lastTick = now;
        Entity entity = Bukkit.getEntity(f.entity);
        if (!(entity instanceof LivingEntity boss) || !boss.isValid() || boss.isDead()) {
            hideBar(f);
            return; // unloaded chunk or dying; reconcile() decides when it is lost for good
        }
        f.lastLocation = boss.getLocation();
        List<Player> present = playersIn(boss, f.def.arena());
        for (Player p : present) {
            f.presenceMs.merge(p.getUniqueId(), dt, Long::sum);
        }
        updateBar(f, boss, present);
        if (f.invulnerableUntil > 0 && now >= f.invulnerableUntil) {
            boss.setInvulnerable(false);
            f.invulnerableUntil = 0;
        }
        if (present.isEmpty()) {
            if (f.emptySince == 0) {
                f.emptySince = now;
            } else if (f.def.evadeSeconds() > 0 && now - f.emptySince >= f.def.evadeSeconds() * 1000L) {
                evade(f, boss);
                f.emptySince = 0;
            }
        } else {
            f.emptySince = 0;
        }
        leash(f, boss);
        if (!present.isEmpty() && f.def.regenAfterSeconds() > 0 && now - f.lastDamaged >= f.def.regenAfterSeconds() * 1000L) {
            double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
            boss.setHealth(Math.min(max, boss.getHealth() + max * 0.03 * dt / 1000.0));
        }
        int target = phaseFor(f, boss, now);
        while (f.phase < target) {
            enterPhase(f, boss, f.phase + 1, true);
        }
        if (!f.enraged && f.def.enrageAfterSeconds() > 0 && now - f.startedAt >= f.def.enrageAfterSeconds() * 1000L) {
            f.enraged = true;
            boss.setGlowing(true);
            tell(present, "phase.enrage", Placeholders.create().parsed("boss", f.def.display()));
        }
        runAbilities(f, boss, present, now);
        abilities.runPending(f, now);
        abilities.tickZones(f, boss, now);
        if (now - f.lastSaved >= settings.saveLedgerSeconds() * 1000L) {
            f.lastSaved = now;
            saveLedger(f, boss);
        }
    }

    private List<Player> playersIn(LivingEntity boss, double radius) {
        List<Player> out = new ArrayList<>();
        double r2 = radius * radius;
        for (Player p : boss.getWorld().getPlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE && !p.hasPermission("nexusbosses.admin.bypass")) {
                continue;
            }
            if (p.getLocation().distanceSquared(boss.getLocation()) <= r2) {
                out.add(p);
            }
        }
        return out;
    }

    /** The phase a fight should be in right now (never lower than the current one). */
    int phaseFor(BossFight f, LivingEntity boss, long now) {
        double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
        double pct = max <= 0 ? 100 : boss.getHealth() / max * 100.0;
        long elapsed = (now - f.startedAt) / 1000;
        List<BossDefinition.Phase> phases = f.def.phases();
        for (int i = phases.size() - 1; i >= 0; i--) {
            BossDefinition.Phase p = phases.get(i);
            if (pct <= p.healthPercent() || p.afterSeconds() > 0 && elapsed >= p.afterSeconds()) {
                return Math.max(f.phase, i);
            }
        }
        return f.phase;
    }

    private void enterPhase(BossFight f, LivingEntity boss, int index, boolean announce) {
        f.phase = index;
        BossDefinition.Phase p = f.def.phases().get(index);
        f.nextAbility.clear();
        long now = clock.getAsLong();
        for (int i = 0; i < p.abilities().size(); i++) {
            f.nextAbility.put(i, now + Math.min(p.abilities().get(i).everySeconds(), 6) * 1000L);
        }
        if (!announce) {
            return;
        }
        if (p.healPercent() > 0) {
            double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
            boss.setHealth(Math.min(max, boss.getHealth() + max * p.healPercent() / 100.0));
        }
        if (p.invulnerableSeconds() > 0) {
            boss.setInvulnerable(true);
            f.invulnerableUntil = now + p.invulnerableSeconds() * 1000L;
        }
        if (!p.message().isBlank()) {
            for (Player pl : playersIn(boss, f.def.arena())) {
                pl.sendMessage(dev.nexus.core.message.TextFormatter.parse(p.message()));
            }
        }
    }

    private void runAbilities(BossFight f, LivingEntity boss, List<Player> present, long now) {
        if (present.isEmpty() || f.invulnerableUntil > 0) {
            return;
        }
        List<BossDefinition.Ability> list = f.def.phases().get(f.phase).abilities();
        for (int i = 0; i < list.size(); i++) {
            long due = f.nextAbility.getOrDefault(i, now);
            if (now < due) {
                continue;
            }
            BossDefinition.Ability a = list.get(i);
            f.nextAbility.put(i, now + a.everySeconds() * 1000L);
            abilities.start(f, boss, a, present, now);
        }
    }

    private void leash(BossFight f, LivingEntity boss) {
        Location home = f.home;
        if (home.getWorld() == null) {
            return;
        }
        if (!home.getWorld().equals(boss.getWorld()) || home.distanceSquared(boss.getLocation()) > f.def.leash() * f.def.leash()) {
            boss.teleport(home);
            double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
            boss.setHealth(Math.min(max, boss.getHealth() + max * 0.1));
            if (boss instanceof org.bukkit.entity.Mob m) {
                m.setTarget(null);
            }
            for (Player p : playersIn(boss, f.def.arena() * 2)) {
                p.sendMessage(messages.get("fight.leashed", Placeholders.create().parsed("boss", f.def.display())));
            }
        }
    }

    /** Nobody was near for a while: full health, no damage on the books, back to the first phase. */
    private void evade(BossFight f, LivingEntity boss) {
        double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
        boss.setHealth(max);
        mobs.tracked(boss).ifPresent(t -> t.damage().clear());
        f.restored.clear();
        f.presenceMs.clear();
        f.lastHit.clear();
        f.phase = 0;
        f.enraged = false;
        f.pending.clear();
        f.zones.clear();
        abilities.clearAdds(f);
        enterPhase(f, boss, 0, false);
    }

    private void updateBar(BossFight f, LivingEntity boss, List<Player> present) {
        if (f.bar == null) {
            f.bar = org.bukkit.Bukkit.createBossBar(f.def.display(), f.def.barColor(), f.def.barStyle());
        }
        double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
        f.bar.setProgress(Math.max(0, Math.min(1, boss.getHealth() / max)));
        f.bar.setTitle(plainTitle(f));
        Set<Player> keep = new HashSet<>(present);
        for (Player p : List.copyOf(f.bar.getPlayers())) {
            if (!keep.contains(p)) {
                f.bar.removePlayer(p);
            }
        }
        for (Player p : present) {
            if (!f.bar.getPlayers().contains(p)) {
                f.bar.addPlayer(p);
            }
        }
    }

    private String plainTitle(BossFight f) {
        String name = f.def.display().replaceAll("<[^>]*>", "");
        return name + (f.def.phases().size() > 1 ? " - " + f.phaseName() : "") + (f.enraged ? " (enraged)" : "");
    }

    private void hideBar(BossFight f) {
        if (f.bar != null) {
            f.bar.removeAll();
        }
    }

    private void tell(List<Player> to, String key, Placeholders ph) {
        for (Player p : to) {
            messages.send(p, key, ph);
        }
    }

    private void saveLedger(BossFight f, LivingEntity boss) {
        if (f.instanceKey != null) {
            return;
        }
        Map<UUID, Double> dmg = totalDamage(f, boss.getUniqueId());
        BossStore.State old = states.get(f.key);
        saveState(new BossStore.State(f.key, f.def.id(), BossStore.State.ALIVE, 0, f.entity.toString(), boss.getWorld().getName(), f.home.getX(), f.home.getY(),
                f.home.getZ(), f.startedAt, BossFight.encode(dmg, f.presenceMs)));
    }

    /** Damage from before a restart plus what NexusMobs recorded since. */
    private Map<UUID, Double> totalDamage(BossFight f, UUID entity) {
        Map<UUID, Double> total = new LinkedHashMap<>(f.restored);
        Entity e = Bukkit.getEntity(entity);
        if (e != null) {
            mobs.tracked(e).ifPresent(t -> t.damage().forEach((id, d) -> total.merge(id, d, Double::sum)));
        }
        return total;
    }

    /** Live ranking of a boss that is still standing: most damage first. */
    public List<Map.Entry<UUID, Double>> liveRanking(String key) {
        BossFight f = fights.get(key);
        if (f == null) {
            return List.of();
        }
        return totalDamage(f, f.entity).entrySet().stream().filter(e -> e.getValue() > LEDGER_FLOOR)
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed()).toList();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        String key = byEntity.get(event.getEntity().getUniqueId());
        if (key == null) {
            return;
        }
        BossFight f = fights.get(key);
        if (f == null) {
            return;
        }
        Player attacker = playerOf(event.getDamager());
        long now = clock.getAsLong();
        f.lastDamaged = now;
        if (attacker != null) {
            f.lastHit.put(attacker.getUniqueId(), now);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onAnyDamage(EntityDamageEvent event) {
        // a boss in its invulnerable seconds takes nothing; the flag alone does not stop every damage source
        String key = byEntity.get(event.getEntity().getUniqueId());
        BossFight f = key == null ? null : fights.get(key);
        if (f != null && f.invulnerableUntil > 0) {
            event.setCancelled(true);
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

    // ------------------------------------------------------------------ death, ranking, rewards

    @EventHandler(priority = EventPriority.MONITOR)
    public void onMobKilled(MobKilledEvent event) {
        String key = byEntity.get(event.entity().getUniqueId());
        BossFight f = key == null ? null : fights.get(key);
        if (f == null) {
            return;
        }
        fights.remove(key);
        byEntity.remove(f.entity);
        long now = clock.getAsLong();
        Map<UUID, Double> damage = new LinkedHashMap<>(f.restored);
        event.damage().forEach((id, d) -> damage.merge(id, d, Double::sum));
        finish(f);
        kills++;
        Map<UUID, Integer> presence = new HashMap<>();
        f.presenceMs.forEach((id, ms) -> presence.put(id, (int) (ms / 1000)));
        Map<UUID, Integer> lastHitAgo = new HashMap<>();
        f.lastHit.forEach((id, at) -> lastHitAgo.put(id, (int) Math.max(0, (now - at) / 1000)));
        // players restored from the ledger of an earlier run have no hit times: treat them as active
        f.restored.keySet().forEach(id -> lastHitAgo.putIfAbsent(id, 0));
        Set<UUID> present = new HashSet<>();
        Map<UUID, UUID> parties = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        for (Player p : event.entity().getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(event.entity().getLocation()) <= f.def.arena() * f.def.arena() && !p.isDead()) {
                present.add(p.getUniqueId());
            }
        }
        Set<UUID> candidates = new HashSet<>(damage.keySet());
        candidates.addAll(present);
        for (UUID id : candidates) {
            UUID party = partyLookup.apply(id);
            if (party != null) {
                parties.put(id, party);
            }
            Player online = Bukkit.getPlayer(id);
            names.put(id, online != null ? online.getName() : Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName()).orElse(id.toString().substring(0, 8)));
        }
        List<Ranking.Entry> ranking = Ranking.build(f.def, damage, presence, lastHitAgo, parties, names, present);
        leechRefused += (int) ranking.stream().filter(e -> !e.rewarded() && e.damage() > 0).count();
        String killId = UUID.randomUUID().toString();
        long duration = Math.max(0, now - f.startedAt);
        String top = ranking.stream().filter(e -> e.rank() == 1).map(Ranking.Entry::name).findFirst().orElse("");
        BossStore.Kill kill = new BossStore.Kill(killId, f.def.id(), key, now, duration, (int) ranking.stream().filter(Ranking.Entry::rewarded).count(), top,
                f.instanceKey == null ? "" : f.instanceKey);
        List<BossStore.Row> rows = ranking.stream().filter(e -> e.damage() > 0 || e.rewarded())
                .map(e -> new BossStore.Row(killId, e.player(), e.name(), e.damage(), e.presenceSeconds(), e.rank(), e.reason().name(), e.table(), false)).toList();
        lastKills.put(f.def.id(), kill);
        if (f.instanceKey == null) {
            BossStore.State old = states.get(key);
            int minutes = f.def.spawn().respawnMinutes();
            saveState(new BossStore.State(key, f.def.id(), BossStore.State.WAITING, minutes > 0 ? now + minutes * 60_000L : Long.MAX_VALUE, "",
                    old != null ? old.world() : f.home.getWorld().getName(), f.home.getX(), f.home.getY(), f.home.getZ(), 0, ""));
        }
        BossKilledEvent killed = new BossKilledEvent(f.def, key, f.instanceKey, killId, duration, List.copyOf(ranking));
        Location where = event.entity().getLocation();
        for (Ranking.Entry e : ranking) {
            if (!e.rewarded()) {
                continue;
            }
            Player p = Bukkit.getPlayer(e.player());
            if (p != null) {
                CustomProgress.fire(p, "boss.kill", 1, where);
                CustomProgress.fire(p, "boss.kill." + f.def.id(), 1, where);
            }
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean written = false;
            try {
                written = store.recordKill(kill, rows);
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.SEVERE, "Could not record the kill of " + key + " (" + killId + "): " + ex.getMessage()
                        + ". Rewards for " + rows.size() + " players were not stored.", ex);
            }
            boolean ok = written;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (ok) {
                    for (BossStore.Row r : rows) {
                        deliver(r);
                    }
                }
                if (f.instanceKey == null) {
                    announcer.killed(f.def, ranking, duration);
                }
            });
        });
        Bukkit.getPluginManager().callEvent(killed);
    }

    /** Cleans up after a fight that is over (death, cancel): bar, adds, zones. */
    private void finish(BossFight f) {
        fights.remove(f.key);
        byEntity.remove(f.entity);
        if (f.bar != null) {
            f.bar.removeAll();
            f.bar = null;
        }
        f.pending.clear();
        f.zones.clear();
        abilities.clearAdds(f);
    }

    /**
     * Hands out one stored reward to an online player, once. The row is claimed in the database first; only the caller whose update
     * changed the row gives the reward, so a second kill handler, a join and a reload can never pay twice.
     */
    public void deliver(BossStore.Row row) {
        if (row.table().isBlank()) {
            return;
        }
        Player player = Bukkit.getPlayer(row.player());
        if (player == null || loot == null) {
            return;
        }
        if (loot.table(row.table()) == null) {
            plugin.getLogger().warning("Reward table '" + row.table() + "' does not exist; the reward of " + row.name() + " stays unclaimed.");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean won;
            try {
                won = store.claim(row.killId(), row.player());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not claim a boss reward for " + row.name() + ": " + e.getMessage());
                return;
            }
            if (!won) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> give(row, player));
        });
    }

    private void give(BossStore.Row row, Player player) {
        try {
            Player live = Bukkit.getPlayer(row.player());
            Player target = live != null ? live : player;
            LootResult result = loot.roll(row.table(), loot.context(target));
            loot.give(target, result);
            rewardsGiven++;
            messages.send(target, row.rank() > 0 ? "reward.ranked" : "reward.shared",
                    Placeholders.create().add("rank", row.rank()).add("damage", Math.round(row.damage())).add("table", row.table()));
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Reward '" + row.table() + "' for " + row.name() + " failed, it will be tried again: " + e);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    store.unclaim(row.killId(), row.player());
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Could not release the claim of " + row.name() + " (kill " + row.killId() + "): " + ex.getMessage());
                }
            });
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!settings.deliverOnJoin()) {
            return;
        }
        UUID id = event.getPlayer().getUniqueId();
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            try {
                List<BossStore.Row> rows = store.unclaimedFor(id);
                if (!rows.isEmpty()) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        messages.send(Bukkit.getPlayer(id) == null ? event.getPlayer() : Bukkit.getPlayer(id), "reward.pending", Placeholders.of("count", rows.size()));
                        rows.forEach(this::deliver);
                    });
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not look up pending boss rewards for " + event.getPlayer().getName() + ": " + e.getMessage());
            }
        }, 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        for (BossFight f : fights.values()) {
            if (f.bar != null) {
                f.bar.removePlayer(event.getPlayer());
            }
        }
    }

    // ------------------------------------------------------------------ respawn and recovery

    /** Spawns world bosses whose timer ran out. */
    public void respawnTick() {
        long now = clock.getAsLong();
        for (BossStore.State s : List.copyOf(states.values())) {
            if (!BossStore.State.WAITING.equals(s.status()) || s.nextSpawn() > now || fights.containsKey(s.key())) {
                continue;
            }
            BossDefinition def = defs.get(s.bossId());
            World w = Bukkit.getWorld(s.world());
            if (def == null || w == null) {
                continue;
            }
            Location at = new Location(w, s.x(), s.y(), s.z());
            SpawnResult r = spawn(def.id(), at);
            if (!r.ok() && r.status() != Status.ALREADY_ALIVE) {
                // try again a little later instead of every check
                saveState(new BossStore.State(s.key(), s.bossId(), BossStore.State.WAITING, now + 30_000, "", s.world(), s.x(), s.y(), s.z(), 0, ""));
            }
        }
    }

    /**
     * Compares the saved state with the world. A boss whose chunk is loaded but whose entity is gone (crash, removed by another plugin)
     * is declared lost and put back on a short timer, so no world boss stays missing.
     */
    public void reconcile() {
        long now = clock.getAsLong();
        for (BossStore.State s : List.copyOf(states.values())) {
            if (!BossStore.State.ALIVE.equals(s.status())) {
                continue;
            }
            BossFight f = fights.get(s.key());
            World w = Bukkit.getWorld(s.world());
            if (w == null) {
                continue;
            }
            Location last = f != null && f.lastLocation != null ? f.lastLocation : new Location(w, s.x(), s.y(), s.z());
            if (last.getWorld() == null || !last.getWorld().isChunkLoaded(last.getBlockX() >> 4, last.getBlockZ() >> 4)) {
                continue;
            }
            Entity e = f != null ? Bukkit.getEntity(f.entity) : null;
            if (e != null && e.isValid()) {
                continue;
            }
            plugin.getLogger().warning("World boss " + s.key() + " is not in its loaded chunk any more; it returns in " + settings.lostRespawnSeconds() + " seconds.");
            if (f != null) {
                finish(f);
            }
            saveState(new BossStore.State(s.key(), s.bossId(), BossStore.State.WAITING, now + settings.lostRespawnSeconds() * 1000L, "", s.world(), s.x(), s.y(),
                    s.z(), 0, ""));
        }
    }

    /** Writes every living world boss's ledger now (shutdown). */
    public void flush() {
        for (BossFight f : fights.values()) {
            Entity e = Bukkit.getEntity(f.entity);
            if (f.instanceKey != null || e == null) {
                continue;
            }
            Map<UUID, Double> dmg = totalDamage(f, f.entity);
            BossStore.State s = new BossStore.State(f.key, f.def.id(), BossStore.State.ALIVE, 0, f.entity.toString(), e.getWorld().getName(), f.home.getX(),
                    f.home.getY(), f.home.getZ(), f.startedAt, BossFight.encode(dmg, f.presenceMs));
            states.put(s.key(), s);
            try {
                store.saveState(s);
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Could not save the ledger of " + f.key + ": " + ex.getMessage());
            }
        }
    }

    public void shutdown() {
        flush();
        for (BossFight f : fights.values()) {
            if (f.bar != null) {
                f.bar.removeAll();
            }
        }
    }
}
