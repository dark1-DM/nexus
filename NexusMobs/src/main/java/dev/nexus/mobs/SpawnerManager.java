package dev.nexus.mobs;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/** Placed spawners: keep up to {@code max} mobs alive near a point while a player is close. Stored in the database. */
public final class SpawnerManager implements Runnable {

    private final org.bukkit.plugin.Plugin plugin;
    private final MobService mobs;
    private final MobStore store;
    private final LongSupplier clock;
    private final Random random;
    private final Map<String, MobStore.SpawnerRow> spawners = new ConcurrentHashMap<>();
    private final Map<String, Long> lastSpawn = new ConcurrentHashMap<>();
    private final java.util.function.Predicate<Location> standable;

    public SpawnerManager(org.bukkit.plugin.Plugin plugin, MobService mobs, MobStore store, LongSupplier clock, Random random) {
        this(plugin, mobs, store, clock, random, SpawnerManager::walkable);
    }

    /** {@code standable} says whether a mob can stand at a location (room for its body, ground below). Tests pass their own. */
    SpawnerManager(org.bukkit.plugin.Plugin plugin, MobService mobs, MobStore store, LongSupplier clock, Random random,
                   java.util.function.Predicate<Location> standable) {
        this.standable = standable;
        this.plugin = plugin;
        this.mobs = mobs;
        this.store = store;
        this.clock = clock;
        this.random = random;
    }

    public void load() throws SQLException {
        spawners.clear();
        for (MobStore.SpawnerRow r : store.spawners()) {
            spawners.put(r.id(), r);
        }
    }

    public List<MobStore.SpawnerRow> all() {
        return new ArrayList<>(spawners.values());
    }

    public Optional<MobStore.SpawnerRow> get(String id) {
        return Optional.ofNullable(spawners.get(id));
    }

    public MobStore.SpawnerRow add(String def, Location at, int radius, int max, int cooldownSeconds, int activationRange) throws SQLException {
        String id = def.length() > 12 ? def.substring(0, 12) : def;
        int n = 1;
        while (spawners.containsKey(id + "-" + n)) {
            n++;
        }
        MobStore.SpawnerRow row = new MobStore.SpawnerRow(id + "-" + n, def, at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ(),
                Math.max(1, radius), Math.max(1, max), Math.max(1, cooldownSeconds), Math.max(4, activationRange));
        store.saveSpawner(row);
        spawners.put(row.id(), row);
        return row;
    }

    public boolean remove(String id) throws SQLException {
        spawners.remove(id);
        lastSpawn.remove(id);
        return store.deleteSpawner(id);
    }

    @Override
    public void run() {
        long now = clock.getAsLong();
        for (MobStore.SpawnerRow s : spawners.values()) {
            tick(s, now);
        }
    }

    /** One spawner: returns true when it spawned a mob. */
    boolean tick(MobStore.SpawnerRow s, long now) {
        World w = Bukkit.getWorld(s.world());
        if (w == null || !w.isChunkLoaded(s.x() >> 4, s.z() >> 4)) {
            return false;
        }
        if (now - lastSpawn.getOrDefault(s.id(), 0L) < s.cooldownSeconds() * 1000L) {
            return false;
        }
        Location center = new Location(w, s.x() + 0.5, s.y(), s.z() + 0.5);
        boolean near = false;
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(center) <= (double) s.activationRange() * s.activationRange()) {
                near = true;
                break;
            }
        }
        if (!near || mobs.aliveOfSpawner(s.id()) >= s.max()) {
            return false;
        }
        for (int tries = 0; tries < 6; tries++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double d = random.nextDouble() * s.radius();
            Location spot = center.clone().add(Math.cos(angle) * d, 0, Math.sin(angle) * d);
            // keep the height of the spawner when the spot is open, else search a little up and down
            for (int dy : new int[]{0, 1, -1, 2, -2}) {
                Location l = spot.clone().add(0, dy, 0);
                if (standable.test(l)) {
                    MobService.SpawnResult r = mobs.spawn(s.def(), l, TrackedMob.Source.SPAWNER, s.id());
                    if (r.ok()) {
                        lastSpawn.put(s.id(), now);
                        return true;
                    }
                    if (r.status() == MobService.Status.UNKNOWN) {
                        plugin.getLogger().log(Level.WARNING, "Spawner " + s.id() + " uses the unknown mob '" + s.def() + "'.");
                    }
                    return false;
                }
            }
        }
        return false;
    }

    private static boolean walkable(Location l) {
        return l.getBlock().isPassable() && l.clone().add(0, 1, 0).getBlock().isPassable() && !l.clone().add(0, -1, 0).getBlock().isPassable();
    }
}
