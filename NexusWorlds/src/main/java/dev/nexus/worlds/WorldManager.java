package dev.nexus.worlds;

import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.core.teleport.TeleportService;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Creates, loads, changes, backs up, regenerates and deletes the worlds this plugin manages. Public methods are called on the main thread.
 * Zipping and deleting folders runs on {@code async}; everything that touches Bukkit worlds runs on {@code sync}.
 * A world that is not in the managed table is never unloaded, regenerated or deleted, whatever its name.
 */
public final class WorldManager {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** What a list shows: a managed world or one that belongs to the server or another plugin. */
    public record View(String name, boolean managed, boolean loaded, World.Environment environment, int players, ManagedWorld record) {
    }

    private final Logger log;
    private final WorldStore store;
    private final WorldAccess access;
    private final TeleportService teleports;
    private final Path backupDir;
    private final Executor sync;
    private final Executor async;
    private final LongSupplier clock;
    private volatile WorldSettings settings;
    private final Map<String, ManagedWorld> managed = new LinkedHashMap<>();
    private final Set<String> busy = new HashSet<>();

    public WorldManager(Logger log, WorldStore store, WorldAccess access, TeleportService teleports, WorldSettings settings, Path backupDir,
                        Executor sync, Executor async, LongSupplier clock) throws SQLException {
        this.log = log;
        this.store = store;
        this.access = access;
        this.teleports = teleports;
        this.settings = settings;
        this.backupDir = backupDir;
        this.sync = sync;
        this.async = async;
        this.clock = clock;
        reloadTable();
    }

    public void settings(WorldSettings s) {
        this.settings = s;
    }

    public WorldSettings settings() {
        return settings;
    }

    private void reloadTable() throws SQLException {
        managed.clear();
        for (ManagedWorld w : store.all(settings.serverId())) {
            managed.put(w.name(), w);
        }
    }

    public Path backupDir() {
        return backupDir;
    }

    // ------------------------------------------------------------------ reading

    public Optional<ManagedWorld> managed(String name) {
        return Optional.ofNullable(managed.get(name.toLowerCase(Locale.ROOT)));
    }

    public List<ManagedWorld> managedWorlds() {
        return new ArrayList<>(managed.values());
    }

    public boolean isLoaded(String name) {
        return access.get(name) != null;
    }

    /** Managed worlds first, then every other loaded world. */
    public List<View> views() {
        List<View> out = new ArrayList<>();
        for (ManagedWorld m : managed.values()) {
            World w = access.get(m.name());
            out.add(new View(m.name(), true, w != null, m.spec().environment(), w == null ? 0 : w.getPlayers().size(), m));
        }
        List<World> others = new ArrayList<>(access.all());
        others.sort(Comparator.comparing(World::getName));
        for (World w : others) {
            if (!managed.containsKey(w.getName())) {
                out.add(new View(w.getName(), false, true, w.getEnvironment(), w.getPlayers().size(), null));
            }
        }
        return out;
    }

    public Optional<View> view(String name) {
        return views().stream().filter(v -> v.name().equalsIgnoreCase(name)).findFirst();
    }

    public long sizeOf(String name) {
        return WorldFiles.sizeOf(access.folder(name));
    }

    public List<Path> backups(String name) {
        return WorldFiles.backupsOf(backupDir, name);
    }

    // ------------------------------------------------------------------ create

    public Result create(WorldSpec spec, String actor) {
        String name = spec.name();
        if (!WorldSpec.NAME.matcher(name).matches()) {
            return Result.fail("bad-name", name);
        }
        for (String prefix : settings.reservedPrefixes()) {
            if (name.startsWith(prefix)) {
                return Result.fail("reserved-name", prefix);
            }
        }
        if (managed.size() >= settings.maxWorlds()) {
            return Result.fail("too-many", String.valueOf(settings.maxWorlds()));
        }
        if (access.get(name) != null || managed.containsKey(name) || Files.exists(access.folder(name))) {
            return Result.fail("name-taken", name);
        }
        if (!busy.add(name)) {
            return Result.fail("busy", name);
        }
        try {
            World w = access.load(spec.creator());
            if (w == null) {
                return Result.fail("create-failed", name);
            }
            // keep the seed the server picked, so a later load or regenerate does not start from a different world
            WorldSpec real = spec.seed() == null ? spec.withSeed(w.getSeed()) : spec;
            ManagedWorld record = new ManagedWorld(real, settings.defaultAutoload(), settings.defaultPvp(), clock.getAsLong(), actor);
            apply(w, record);
            try {
                store.save(settings.serverId(), record);
            } catch (SQLException e) {
                log.warning("World " + name + " was created but could not be saved to the database: " + e.getMessage());
                return Result.fail("database", name);
            }
            managed.put(name, record);
            return Result.ok("created", name);
        } finally {
            busy.remove(name);
        }
    }

    private void apply(World w, ManagedWorld m) {
        w.setDifficulty(m.spec().difficulty());
        w.setPVP(m.pvp());
    }

    // ------------------------------------------------------------------ load and unload

    /** Loads every managed world marked autoload, one per {@code load-interval-ticks}. {@code later} schedules a task after n ticks. */
    public void loadAutoloadWorlds(java.util.function.BiConsumer<Runnable, Long> later) {
        long delay = 1;
        for (ManagedWorld m : managedWorlds()) {
            if (m.autoload()) {
                later.accept(() -> {
                    Result r = load(m.name());
                    if (!r.ok()) {
                        log.warning("Could not load world " + m.name() + ": " + r.key() + " " + r.detail());
                    }
                }, delay);
                delay += settings.loadIntervalTicks();
            }
        }
    }

    public Result load(String name) {
        ManagedWorld m = managed.get(name.toLowerCase(Locale.ROOT));
        if (m == null) {
            return Result.fail("not-managed", name);
        }
        if (access.get(m.name()) != null) {
            return Result.ok("already-loaded", m.name());
        }
        if (busy.contains(m.name())) {
            return Result.fail("busy", m.name());
        }
        try {
            World w = access.load(m.spec().creator());
            if (w == null) {
                return Result.fail("load-failed", m.name());
            }
            apply(w, m);
            return Result.ok("loaded", m.name());
        } catch (RuntimeException e) {
            log.warning("Loading world " + m.name() + " failed: " + e);
            return Result.fail("load-failed", m.name());
        }
    }

    public CompletableFuture<Result> unload(String name) {
        ManagedWorld m = managed.get(name.toLowerCase(Locale.ROOT));
        if (m == null) {
            return CompletableFuture.completedFuture(Result.fail("not-managed", name));
        }
        World w = access.get(m.name());
        if (w == null) {
            return CompletableFuture.completedFuture(Result.ok("already-unloaded", m.name()));
        }
        if (!busy.add(m.name())) {
            return CompletableFuture.completedFuture(Result.fail("busy", m.name()));
        }
        return evacuate(w).thenApplyAsync(ok -> {
            try {
                if (!ok || !access.unload(w, true)) {
                    return Result.fail("unload-failed", m.name());
                }
                return Result.ok("unloaded", m.name());
            } finally {
                busy.remove(m.name());
            }
        }, sync);
    }

    private Location fallback(World avoid) {
        World target = settings.fallbackWorld().isBlank() ? null : access.get(settings.fallbackWorld());
        if (target == null || target.equals(avoid)) {
            target = access.all().stream().filter(x -> !x.equals(avoid)).findFirst().orElse(null);
        }
        return target == null ? null : target.getSpawnLocation();
    }

    /** Sends every player in the world to the fallback spawn. Completes with false when somebody could not be moved. */
    private CompletableFuture<Boolean> evacuate(World w) {
        List<Player> players = new ArrayList<>(w.getPlayers());
        if (players.isEmpty()) {
            return CompletableFuture.completedFuture(true);
        }
        Location to = fallback(w);
        if (to == null) {
            return CompletableFuture.completedFuture(false);
        }
        List<CompletableFuture<TeleportResult>> moves = new ArrayList<>();
        for (Player p : players) {
            moves.add(teleports.teleport(p, to, TeleportRequest.instant("worlds")));
        }
        return CompletableFuture.allOf(moves.toArray(CompletableFuture[]::new)).handleAsync((v, err) -> err == null && w.getPlayers().isEmpty(), sync);
    }

    // ------------------------------------------------------------------ delete and regenerate

    /** Backs the world up, then removes it and its row. */
    public CompletableFuture<Result> delete(String name) {
        ManagedWorld m = managed.get(name.toLowerCase(Locale.ROOT));
        if (m == null) {
            return CompletableFuture.completedFuture(Result.fail("not-managed", name));
        }
        if (!busy.add(m.name())) {
            return CompletableFuture.completedFuture(Result.fail("busy", m.name()));
        }
        return backupAndWipe(m).thenApplyAsync(r -> {
            try {
                if (!r.ok()) {
                    return r;
                }
                try {
                    store.remove(settings.serverId(), m.name());
                } catch (SQLException e) {
                    log.warning("World " + m.name() + " was deleted but its database row could not be removed: " + e.getMessage());
                }
                managed.remove(m.name());
                return Result.ok("deleted", r.detail());
            } finally {
                busy.remove(m.name());
            }
        }, sync);
    }

    /** Backs the world up, wipes it and creates it again from {@code newSeed} (random when null). Settings and the record are kept. */
    public CompletableFuture<Result> regenerate(String name, Long newSeed) {
        ManagedWorld m = managed.get(name.toLowerCase(Locale.ROOT));
        if (m == null) {
            return CompletableFuture.completedFuture(Result.fail("not-managed", name));
        }
        if (!busy.add(m.name())) {
            return CompletableFuture.completedFuture(Result.fail("busy", m.name()));
        }
        boolean wasLoaded = access.get(m.name()) != null;
        return backupAndWipe(m).thenApplyAsync(r -> {
            try {
                if (!r.ok()) {
                    return r;
                }
                WorldSpec spec = m.spec().withSeed(newSeed);
                World w = access.load(spec.creator());
                if (w == null) {
                    return Result.fail("create-failed", m.name());
                }
                ManagedWorld updated = m.with(spec.withSeed(w.getSeed()));
                apply(w, updated);
                try {
                    store.save(settings.serverId(), updated);
                } catch (SQLException e) {
                    log.warning("World " + m.name() + " was regenerated but its database row could not be saved: " + e.getMessage());
                }
                managed.put(m.name(), updated);
                if (!wasLoaded) {
                    access.unload(w, true);
                }
                return Result.ok("regenerated", r.detail());
            } finally {
                busy.remove(m.name());
            }
        }, sync);
    }

    /**
     * Unloads the world (players go to the fallback spawn), zips its folder, checks the zip, then deletes the folder.
     * If any step before the delete fails, the world is loaded again and nothing is lost. Success carries the backup file name as detail.
     */
    private CompletableFuture<Result> backupAndWipe(ManagedWorld m) {
        String name = m.name();
        Path folder = access.folder(name);
        Path root = access.root();
        long needed = Math.max(settings.minFreeBytes(), WorldFiles.sizeOf(folder));
        try {
            Files.createDirectories(backupDir);
            if (Files.getFileStore(backupDir).getUsableSpace() < needed) {
                return CompletableFuture.completedFuture(Result.fail("low-disk", name));
            }
        } catch (IOException e) {
            return CompletableFuture.completedFuture(Result.fail("backup-failed", e.getMessage()));
        }
        World w = access.get(name);
        boolean wasLoaded = w != null;
        CompletableFuture<Boolean> unloaded = wasLoaded ? evacuate(w).thenApplyAsync(ok -> ok && access.unload(w, true), sync)
                : CompletableFuture.completedFuture(true);
        return unloaded.thenComposeAsync(ok -> {
            if (!ok) {
                return CompletableFuture.completedFuture(Result.fail("unload-failed", name));
            }
            String file = name + "-" + STAMP.format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(clock.getAsLong()), ZoneId.systemDefault())) + ".zip";
            Path zip = backupDir.resolve(file);
            return CompletableFuture.supplyAsync(() -> {
                try {
                    if (Files.isDirectory(folder)) {
                        WorldFiles.backup(folder, zip);
                    } else {
                        return Result.fail("backup-failed", "world folder not found");
                    }
                } catch (IOException | RuntimeException e) {
                    return Result.fail("backup-failed", String.valueOf(e.getMessage()));
                }
                if (!WorldFiles.deleteWorldFolder(root, name)) {
                    return Result.fail("delete-failed", name);
                }
                WorldFiles.prune(backupDir, name, settings.keepBackups());
                return Result.ok("wiped", file);
            }, async).thenApplyAsync(r -> {
                if (!r.ok() && wasLoaded && r.key().equals("backup-failed") && Files.isDirectory(folder)) {
                    access.load(m.spec().creator()); // the backup failed before anything was deleted: put the world back in play
                }
                return r;
            }, sync);
        }, sync);
    }

    // ------------------------------------------------------------------ settings

    public Result setDifficulty(String name, Difficulty d) {
        return change(name, m -> m.difficulty(d), w -> w.setDifficulty(d));
    }

    public Result setPvp(String name, boolean pvp) {
        return change(name, m -> m.pvp(pvp), w -> w.setPVP(pvp));
    }

    public Result setAutoload(String name, boolean autoload) {
        return change(name, m -> m.autoload(autoload), w -> { });
    }

    private Result change(String name, java.util.function.UnaryOperator<ManagedWorld> edit, java.util.function.Consumer<World> live) {
        ManagedWorld m = managed.get(name.toLowerCase(Locale.ROOT));
        if (m == null) {
            return Result.fail("not-managed", name);
        }
        ManagedWorld updated = edit.apply(m);
        try {
            store.save(settings.serverId(), updated);
        } catch (SQLException e) {
            return Result.fail("database", name);
        }
        managed.put(m.name(), updated);
        World w = access.get(m.name());
        if (w != null) {
            live.accept(w);
        }
        return Result.ok("changed", m.name());
    }

    public Result setSpawn(String name, Location where) {
        if (!managed.containsKey(name.toLowerCase(Locale.ROOT))) {
            return Result.fail("not-managed", name);
        }
        World w = access.get(name);
        if (w == null || where.getWorld() == null || !where.getWorld().equals(w)) {
            return Result.fail("not-in-world", name);
        }
        w.setSpawnLocation(where.getBlockX(), where.getBlockY(), where.getBlockZ());
        return Result.ok("spawn-set", name);
    }

    // ------------------------------------------------------------------ teleport

    /** Teleports to the world's spawn. Works for any loaded world, managed or not. */
    public CompletableFuture<TeleportResult> teleport(Player player, String name) {
        World w = access.get(name);
        if (w == null) {
            return CompletableFuture.completedFuture(TeleportResult.FAILED);
        }
        TeleportRequest base = new TeleportRequest(settings.teleportDelay(), true, true, settings.teleportCheckSafe(), null, "worlds");
        return teleports.teleport(player, w.getSpawnLocation(), base);
    }

    /** Number of worlds this manager is working on right now. */
    public int busyCount() {
        return busy.size();
    }
}
