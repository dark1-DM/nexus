package dev.nexus.instances;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Creates, tracks and removes instance worlds.
 * <p>
 * The expensive step is {@code createWorld}, which costs hundreds of milliseconds on the main thread. So the template folder is copied on
 * background threads, and the finished copies wait in a queue from which {@link #processReady()} loads at most one world per call. The
 * plugin calls it every {@code budget.create-interval-ticks}. Everything else that touches a world runs on the main thread.
 */
public final class InstanceManager {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final Plugin plugin;
    private final InstanceStore store;
    private volatile InstanceSettings settings;
    private final Worlds worlds;
    private final Path fallbackContainer;
    private final Path templatesDir;
    private final Supplier<Map<String, InstanceTemplate>> templates;
    private final LongSupplier clock;
    private final ExecutorService copier;

    private final Map<String, Instance> byId = new ConcurrentHashMap<>();
    private final Map<UUID, Location> returns = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerInstance = new ConcurrentHashMap<>();
    private final Deque<Waiting> waiting = new ArrayDeque<>();
    private final ConcurrentLinkedQueue<Instance> ready = new ConcurrentLinkedQueue<>();
    private final Map<String, CompletableFuture<CreateResult>> pending = new ConcurrentHashMap<>();
    private final Map<String, Long> templateBytes = new ConcurrentHashMap<>();
    private final AtomicLong reservedBytes = new AtomicLong();
    private volatile boolean shuttingDown;
    private int created;
    private int closed;
    private int closeRetries;
    private boolean warnedLayout;

    private record Waiting(String template, UUID owner, Collection<UUID> allowed, CompletableFuture<CreateResult> future, long deadline) {
    }

    public InstanceManager(Plugin plugin, InstanceStore store, InstanceSettings settings, Worlds worlds, Path container, Path templatesDir,
                           Supplier<Map<String, InstanceTemplate>> templates, LongSupplier clock) {
        this.plugin = plugin;
        this.store = store;
        this.settings = settings;
        this.worlds = worlds;
        this.fallbackContainer = container.toAbsolutePath().normalize();
        this.templatesDir = templatesDir.toAbsolutePath().normalize();
        this.templates = templates;
        this.clock = clock;
        this.copier = Executors.newFixedThreadPool(settings.copyThreads(), r -> {
            Thread t = new Thread(r, "NexusInstances-copy");
            t.setDaemon(true);
            return t;
        });
    }

    /** Where instance world folders live (see {@link Worlds#root}). */
    private Path container() {
        return worlds.root(fallbackContainer).toAbsolutePath().normalize();
    }

    public InstanceSettings settings() {
        return settings;
    }

    public void settings(InstanceSettings s) {
        this.settings = s;
    }

    // ------------------------------------------------------------------ startup / crash recovery

    /**
     * Removes every instance world left on disk and marks the rows of this server closed. Instances do not survive a restart, so
     * anything with the prefix in the world folder is an orphan. Returns how many folders were removed.
     */
    public int recoverOrphans() {
        int removed = 0;
        try (var dirs = Files.list(container())) {
            for (Path p : (Iterable<Path>) dirs::iterator) {
                String name = p.getFileName().toString();
                if (Files.isDirectory(p) && DiskUtil.isInstanceName(settings.worldPrefix(), name)) {
                    if (DiskUtil.deleteInstanceFolder(container(), settings.worldPrefix(), name)) {
                        removed++;
                    } else {
                        plugin.getLogger().warning("Could not remove the leftover instance folder " + name + ".");
                    }
                }
            }
        } catch (java.io.IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not scan for leftover instances: " + e.getMessage());
        }
        try {
            for (String id : store.openOnServer(settings.serverId())) {
                store.close(id, clock.getAsLong(), "crash");
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not mark old instances closed: " + e.getMessage());
        }
        return removed;
    }

    // ------------------------------------------------------------------ queries

    public Optional<Instance> get(String id) {
        return Optional.ofNullable(byId.get(id.toLowerCase(Locale.ROOT)));
    }

    public List<Instance> all() {
        return new ArrayList<>(byId.values());
    }

    public List<Instance> active() {
        return byId.values().stream().filter(i -> i.state() == Instance.State.ACTIVE).toList();
    }

    /** Instances that use a capacity slot: everything alive that is not a spare in the pool. */
    public int used() {
        return (int) byId.values().stream().filter(i -> i.state() != Instance.State.POOLED && i.state() != Instance.State.CLOSED
                && !(i.pooled() && i.state() != Instance.State.ACTIVE)).count();
    }

    public int pooledCount(String template) {
        return (int) byId.values().stream().filter(i -> i.pooled() && i.template().name().equals(template) && i.state() != Instance.State.CLOSED
                && i.state() != Instance.State.CLOSING).count();
    }

    public int queued() {
        synchronized (waiting) {
            return waiting.size();
        }
    }

    public int loadedWorlds() {
        int n = 0;
        for (World w : worlds.all()) {
            if (DiskUtil.isInstanceName(settings.worldPrefix(), w.getName())) {
                n++;
            }
        }
        return n;
    }

    public int createdTotal() {
        return created;
    }

    public int closedTotal() {
        return closed;
    }

    public long reservedBytes() {
        return reservedBytes.get();
    }

    /** How many players still have an instance or a return place held in memory. */
    int trackedPlayers() {
        return Math.max(returns.size(), playerInstance.size());
    }

    public Optional<Instance> instanceOf(Player p) {
        String id = playerInstance.get(p.getUniqueId());
        if (id != null) {
            Instance i = byId.get(id);
            if (i != null) {
                return Optional.of(i);
            }
        }
        return instanceOfWorld(p.getWorld());
    }

    public Optional<Instance> instanceOfWorld(World w) {
        return byId.values().stream().filter(i -> i.world() != null && i.world().equals(w)).findFirst();
    }

    // ------------------------------------------------------------------ create

    /**
     * Asks for an instance of a template. Completes with the ready instance (a spare from the pool when there is one), or with the reason
     * it was refused. When all slots are taken the request waits in the queue.
     */
    public CompletableFuture<CreateResult> create(String templateName, UUID owner, Collection<UUID> allowed) {
        if (shuttingDown) {
            return CompletableFuture.completedFuture(CreateResult.of(CreateResult.Status.SHUTTING_DOWN, "shutting down"));
        }
        InstanceTemplate t = templates.get().get(templateName.toLowerCase(Locale.ROOT));
        if (t == null) {
            return CompletableFuture.completedFuture(CreateResult.of(CreateResult.Status.UNKNOWN_TEMPLATE, templateName));
        }
        Instance spare = byId.values().stream().filter(i -> i.state() == Instance.State.POOLED && i.template() == t).findFirst().orElse(null);
        if (spare != null && used() < settings.maxActive()) {
            claim(spare, owner, allowed);
            return CompletableFuture.completedFuture(CreateResult.ok(spare));
        }
        if (used() >= settings.maxActive()) {
            return enqueue(t, owner, allowed);
        }
        return start(t, owner, allowed, false);
    }

    private CompletableFuture<CreateResult> enqueue(InstanceTemplate t, UUID owner, Collection<UUID> allowed) {
        synchronized (waiting) {
            if (waiting.size() >= settings.queueMax()) {
                return CompletableFuture.completedFuture(CreateResult.of(CreateResult.Status.QUEUE_FULL, "no free slot and the queue is full"));
            }
            CompletableFuture<CreateResult> f = new CompletableFuture<>();
            waiting.add(new Waiting(t.name(), owner, List.copyOf(allowed), f, clock.getAsLong() + settings.joinWaitSeconds() * 1000L));
            return f;
        }
    }

    private void claim(Instance i, UUID owner, Collection<UUID> allowed) {
        i.owner(owner);
        i.allowed().clear();
        i.allowed().addAll(allowed);
        i.pooled(false);
        i.emptySince(clock.getAsLong());
        i.state(Instance.State.ACTIVE);
        async(() -> store.open(i, settings.serverId()));
    }

    private CompletableFuture<CreateResult> start(InstanceTemplate t, UUID owner, Collection<UUID> allowed, boolean pooled) {
        long estimate = estimateBytes(t);
        if (reservedBytes.get() + estimate > settings.diskQuotaBytes()) {
            return CompletableFuture.completedFuture(CreateResult.of(CreateResult.Status.DISK_FULL, "instance disk quota reached"));
        }
        String id = newId();
        Instance inst = new Instance(id, t, settings.worldPrefix() + id, clock.getAsLong(), pooled);
        inst.owner(owner);
        inst.allowed().addAll(allowed);
        inst.bytes(estimate);
        reservedBytes.addAndGet(estimate);
        byId.put(id, inst);
        CompletableFuture<CreateResult> future = new CompletableFuture<>();
        pending.put(id, future);
        copier.execute(() -> {
            try {
                if (!t.source().isBlank()) {
                    Path src = templatesDir.resolve(t.source()).normalize();
                    if (!src.startsWith(templatesDir) || !Files.isDirectory(src)) {
                        throw new java.io.IOException("template folder '" + t.source() + "' is missing");
                    }
                    Path dst = container().resolve(inst.worldName()).normalize();
                    if (!dst.getParent().equals(container())) {
                        throw new java.io.IOException("bad target");
                    }
                    inst.bytes(DiskUtil.copyTemplate(src, dst));
                }
                inst.state(Instance.State.READY_TO_LOAD);
                ready.add(inst);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Could not prepare instance " + id + ": " + e.getMessage());
                fail(inst, e.getMessage());
            }
        });
        return future;
    }

    private long estimateBytes(InstanceTemplate t) {
        if (t.source().isBlank()) {
            return 4L * 1024 * 1024; // a generated world starts small
        }
        return templateBytes.computeIfAbsent(t.name(), k -> Math.max(1, DiskUtil.sizeOf(templatesDir.resolve(t.source()))));
    }

    private void fail(Instance inst, String why) {
        reservedBytes.addAndGet(-Math.max(0, inst.bytes()));
        byId.remove(inst.id());
        inst.state(Instance.State.CLOSED);
        DiskUtil.deleteInstanceFolder(container(), settings.worldPrefix(), inst.worldName());
        var f = pending.remove(inst.id());
        if (f != null) {
            f.complete(CreateResult.of(CreateResult.Status.FAILED, why == null ? "unknown error" : why));
        }
    }

    /** Main thread. Loads at most one finished copy into a world. Returns true when it loaded one. */
    public boolean processReady() {
        Instance inst = ready.poll();
        if (inst == null) {
            return false;
        }
        if (shuttingDown) {
            fail(inst, "shutting down");
            return false;
        }
        try {
            World w = worlds.load(creator(inst.template(), inst.worldName()));
            if (w == null) {
                fail(inst, "the server refused to create the world");
                return false;
            }
            inst.world(w);
            try {
                Path actual = w.getWorldFolder().toPath().toAbsolutePath().normalize();
                if (!actual.equals(container().resolve(inst.worldName()).normalize()) && !warnedLayout) {
                    warnedLayout = true;
                    plugin.getLogger().warning("World folders are not where expected: " + actual + " instead of "
                            + container().resolve(inst.worldName()) + ". Closing instances may leave files behind.");
                }
            } catch (RuntimeException ignored) {
                // test servers have no world folders
            }
            applyRules(w, inst.template());
            inst.activatedAt(clock.getAsLong());
            inst.emptySince(clock.getAsLong());
            created++;
            if (inst.pooled()) {
                inst.state(Instance.State.POOLED);
            } else {
                inst.state(Instance.State.ACTIVE);
            }
            async(() -> store.open(inst, settings.serverId()));
            var f = pending.remove(inst.id());
            Bukkit.getPluginManager().callEvent(new InstanceCreatedEvent(inst));
            if (f != null) {
                f.complete(CreateResult.ok(inst));
            }
            return true;
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Could not load instance " + inst.id() + ": " + e);
            fail(inst, e.getMessage());
            return false;
        }
    }

    private static WorldCreator creator(InstanceTemplate t, String name) {
        WorldCreator c = new WorldCreator(name).environment(t.environment());
        switch (t.generator()) {
            case "void" -> c.type(WorldType.FLAT).generateStructures(false)
                    .generatorSettings("{\"layers\":[{\"block\":\"minecraft:air\",\"height\":1}],\"biome\":\"minecraft:the_void\"}");
            case "flat" -> c.type(WorldType.FLAT).generateStructures(false);
            case "normal" -> c.type(WorldType.NORMAL);
            default -> { // template: the copied level.dat decides
            }
        }
        return c;
    }

    private void applyRules(World w, InstanceTemplate t) {
        w.setPVP(t.pvp());
        w.setSpawnFlags(t.mobs(), t.mobs());
        w.setDifficulty(t.difficulty());
        w.setKeepSpawnInMemory(false);
        w.setSpawnLocation((int) Math.floor(t.spawnX()), (int) Math.floor(t.spawnY()), (int) Math.floor(t.spawnZ()));
        if (t.fixedTime() != null) {
            w.setTime(t.fixedTime());
            w.setGameRuleValue("doDaylightCycle", "false");
        }
        if (t.storm() != null) {
            w.setStorm(t.storm());
            if (!t.storm()) {
                w.setGameRuleValue("doWeatherCycle", "false");
            }
        }
        if (!t.mobs()) {
            w.setGameRuleValue("doMobSpawning", "false");
        }
        for (var e : t.gamerules().entrySet()) {
            if (w.isGameRule(e.getKey())) {
                w.setGameRuleValue(e.getKey(), e.getValue());
            } else {
                plugin.getLogger().warning("Template " + t.name() + ": unknown game rule '" + e.getKey() + "' ignored.");
            }
        }
    }

    public Location spawnOf(Instance i) {
        InstanceTemplate t = i.template();
        return new Location(i.world(), t.spawnX(), t.spawnY(), t.spawnZ(), t.spawnYaw(), 0);
    }

    // ------------------------------------------------------------------ enter / leave

    public enum EnterResult { OK, NOT_ACTIVE, NOT_ALLOWED, FULL }

    public EnterResult enter(Player p, Instance i) {
        if (i.state() != Instance.State.ACTIVE || i.world() == null) {
            return EnterResult.NOT_ACTIVE;
        }
        boolean already = i.world().equals(p.getWorld());
        if (!i.allowed().isEmpty() && !i.allowed().contains(p.getUniqueId()) && !p.getUniqueId().equals(i.owner())) {
            return EnterResult.NOT_ALLOWED;
        }
        if (!already && i.players() >= i.template().maxPlayers()) {
            return EnterResult.FULL;
        }
        if (!already && !isInstanceWorld(p.getWorld())) {
            Location back = p.getLocation().clone();
            returns.put(p.getUniqueId(), back);
            async(() -> store.saveReturn(p.getUniqueId(), i.id(), back));
        }
        playerInstance.put(p.getUniqueId(), i.id());
        p.teleport(spawnOf(i));
        Bukkit.getPluginManager().callEvent(new PlayerInstanceEvent(p, i, true));
        return EnterResult.OK;
    }

    public boolean isInstanceWorld(World w) {
        return w != null && DiskUtil.isInstanceName(settings.worldPrefix(), w.getName());
    }

    /** Sends the player back to where they came from, or to the fallback spawn when that place is gone. */
    public void leave(Player p) {
        Instance from = instanceOf(p).orElse(null);
        playerInstance.remove(p.getUniqueId());
        Location target = returns.remove(p.getUniqueId());
        if (target == null) {
            try {
                var r = store.returnOf(p.getUniqueId());
                if (r.isPresent()) {
                    target = r.get().toLocation();
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not read the return place of " + p.getName() + ": " + e.getMessage());
            }
        }
        if (target == null || target.getWorld() == null || isInstanceWorld(target.getWorld())) {
            target = fallback();
        }
        if (target != null) {
            p.teleport(target);
        }
        async(() -> store.clearReturn(p.getUniqueId()));
        if (from != null) {
            Bukkit.getPluginManager().callEvent(new PlayerInstanceEvent(p, from, false));
        }
    }

    public Location fallback() {
        World w = settings.fallbackWorld().isBlank() ? null : worlds.get(settings.fallbackWorld());
        if (w == null) {
            for (World candidate : worlds.all()) {
                if (!isInstanceWorld(candidate)) {
                    w = candidate;
                    break;
                }
            }
        }
        return w == null ? null : w.getSpawnLocation();
    }

    /**
     * On join: a player whose saved return place exists but who is not inside a live instance (the instance closed while they were
     * offline, or the server crashed) is sent back and the record is cleared. Returns true when they were moved.
     */
    public boolean recoverPlayer(Player p) {
        try {
            var r = store.returnOf(p.getUniqueId());
            if (r.isEmpty()) {
                return false;
            }
            if (isInstanceWorld(p.getWorld()) && instanceOfWorld(p.getWorld()).filter(Instance::active).isPresent()) {
                returns.put(p.getUniqueId(), r.get().toLocation() == null ? fallback() : r.get().toLocation());
                playerInstance.put(p.getUniqueId(), instanceOfWorld(p.getWorld()).get().id());
                return false;
            }
            Location target = r.get().toLocation();
            if (target == null || isInstanceWorld(target.getWorld())) {
                target = fallback();
            }
            if (target != null) {
                p.teleport(target);
            }
            store.clearReturn(p.getUniqueId());
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not check the return place of " + p.getName() + ": " + e.getMessage());
            return false;
        }
    }

    /** A player left an instance world some other way (command, portal). Forget the return place. */
    public void forget(UUID player) {
        playerInstance.remove(player);
        returns.remove(player);
        async(() -> store.clearReturn(player));
    }

    // ------------------------------------------------------------------ close

    /** Moves everyone out, unloads the world and deletes its folder. Returns false when the world refused to unload (it is retried). */
    public boolean close(Instance inst, String reason) {
        if (inst.state() == Instance.State.CLOSED) {
            return true;
        }
        if (inst.state() == Instance.State.PREPARING || inst.state() == Instance.State.READY_TO_LOAD) {
            ready.remove(inst);
            fail(inst, "closed before it was ready");
            return true;
        }
        inst.state(Instance.State.CLOSING);
        World w = inst.world();
        if (w != null) {
            for (Player p : new ArrayList<>(w.getPlayers())) {
                leave(p);
            }
            for (Player p : new ArrayList<>(w.getPlayers())) { // anyone the fallback could not move
                p.kick(net.kyori.adventure.text.Component.text("The instance was closed."));
            }
            if (!worlds.unload(w, false)) {
                if (++closeRetries <= 50) {
                    return false;
                }
                plugin.getLogger().warning("Instance world " + inst.worldName() + " would not unload; giving up on it.");
            }
        }
        closeRetries = 0;
        finishClose(inst, reason);
        return true;
    }

    private void finishClose(Instance inst, String reason) {
        inst.state(Instance.State.CLOSED);
        byId.remove(inst.id());
        closed++;
        reservedBytes.addAndGet(-Math.max(0, inst.bytes()));
        // players who were offline when it closed: their return place stays in the database and is read on join
        playerInstance.entrySet().removeIf(e -> {
            if (!inst.id().equals(e.getValue())) {
                return false;
            }
            returns.remove(e.getKey());
            return true;
        });
        Bukkit.getPluginManager().callEvent(new InstanceClosedEvent(inst, reason));
        async(() -> store.close(inst.id(), clock.getAsLong(), reason));
        copier.execute(() -> {
            if (!DiskUtil.deleteInstanceFolder(container(), settings.worldPrefix(), inst.worldName())) {
                plugin.getLogger().warning("Could not delete the folder of closed instance " + inst.id() + "; it is removed at the next start.");
            }
        });
        promoteWaiting();
    }

    /** Closes with retries until the world unloads; for use from the periodic task. */
    public void closeNow(Instance inst, String reason) {
        for (int i = 0; i < 60 && !close(inst, reason); i++) {
            // an unload can fail for a moment while chunks are saving; the loop is bounded
        }
    }

    // ------------------------------------------------------------------ periodic work (main thread)

    /** Run about once a second: idle and lifetime limits, waiting requests, spare worlds. */
    public void maintain() {
        long now = clock.getAsLong();
        for (Instance i : all()) {
            if (i.state() != Instance.State.ACTIVE) {
                continue;
            }
            if (i.players() > 0) {
                i.emptySince(now);
            } else if (settings.autoCloseEmpty() && i.template().idleSeconds() > 0 && now - i.emptySince() >= i.template().idleSeconds() * 1000L) {
                close(i, "empty");
                continue;
            }
            if (i.template().ttlMinutes() > 0 && now - i.activatedAt() >= i.template().ttlMinutes() * 60_000L) {
                close(i, "expired");
            }
        }
        // stuck closes: instances that stay in CLOSING are retried
        for (Instance i : all()) {
            if (i.state() == Instance.State.CLOSING) {
                close(i, "retry");
            }
        }
        expireWaiting(now);
        promoteWaiting();
        refillPool();
    }

    private void expireWaiting(long now) {
        List<Waiting> expired = new ArrayList<>();
        synchronized (waiting) {
            waiting.removeIf(w -> {
                if (w.deadline() <= now) {
                    expired.add(w);
                    return true;
                }
                return false;
            });
        }
        for (Waiting w : expired) {
            w.future().complete(CreateResult.of(CreateResult.Status.TIMED_OUT, "waited too long for a free slot"));
        }
    }

    private void promoteWaiting() {
        while (used() < settings.maxActive()) {
            Waiting w;
            synchronized (waiting) {
                w = waiting.poll();
            }
            if (w == null) {
                return;
            }
            if (w.future().isDone()) {
                continue;
            }
            create(w.template(), w.owner(), w.allowed()).whenComplete((r, e) -> {
                if (e != null) {
                    w.future().complete(CreateResult.of(CreateResult.Status.FAILED, String.valueOf(e)));
                } else {
                    w.future().complete(r);
                }
            });
        }
    }

    private void refillPool() {
        if (shuttingDown) {
            return;
        }
        for (InstanceTemplate t : templates.get().values()) {
            int missing = t.poolSize() - pooledCount(t.name());
            // a spare never takes the last slots: players come first
            while (missing > 0 && used() + pooledCount(t.name()) < settings.maxActive()) {
                CompletableFuture<CreateResult> f = start(t, null, List.of(), true);
                if (f.isDone() && !f.join().ok()) {
                    break;
                }
                missing--;
            }
        }
    }

    /** Re-measures the real size of every instance world. Safe to call off the main thread. */
    public void measureDisk() {
        for (Instance i : all()) {
            if (i.state() == Instance.State.ACTIVE || i.state() == Instance.State.POOLED) {
                long real = DiskUtil.sizeOf(container().resolve(i.worldName()));
                long old = i.bytes();
                i.bytes(real);
                reservedBytes.addAndGet(real - old);
            }
        }
    }

    // ------------------------------------------------------------------ shutdown

    /** Stops accepting work, moves players out and closes every instance. Folders are deleted before this returns. */
    public void shutdown() {
        shuttingDown = true;
        synchronized (waiting) {
            for (Waiting w : waiting) {
                w.future().complete(CreateResult.of(CreateResult.Status.SHUTTING_DOWN, "shutting down"));
            }
            waiting.clear();
        }
        for (Instance i : all()) {
            try {
                closeNow(i, "shutdown");
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not close instance " + i.id() + ": " + e);
            }
        }
        copier.shutdown();
        try {
            if (!copier.awaitTermination(15, java.util.concurrent.TimeUnit.SECONDS)) {
                copier.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ helpers

    private interface Sql {
        void run() throws SQLException;
    }

    private void async(Sql sql) {
        try {
            if (!plugin.isEnabled()) {
                sql.run();
                return;
            }
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    sql.run();
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "Database error: " + e.getMessage());
                }
            });
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Database error: " + e.getMessage());
        }
    }

    private String newId() {
        StringBuilder b = new StringBuilder(8);
        do {
            b.setLength(0);
            for (int i = 0; i < 8; i++) {
                b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
        } while (byId.containsKey(b.toString()));
        return b.toString();
    }
}
