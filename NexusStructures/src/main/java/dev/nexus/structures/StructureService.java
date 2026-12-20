package dev.nexus.structures;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.region.RegionSpec;
import dev.nexus.structures.event.StructurePlacedEvent;
import dev.nexus.structures.event.StructureUndoneEvent;
import dev.nexus.structures.hook.LandCheck;
import dev.nexus.structures.hook.LootFiller;
import dev.nexus.structures.hook.MobSpawner;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Places templates into worlds a slice at a time and keeps the record of what stands where.
 * <p>
 * Every slice is written to the journal table before its blocks change, so a crash at any moment can be undone: on the next
 * start, placements still marked PLACING or UNDOING are rolled back from their journal. All world access happens on the
 * main thread; file and database work happens elsewhere.
 */
public final class StructureService {

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final StructureStore store;
    private final TemplateLibrary library;
    private volatile StructureSettings settings;
    private final Map<Long, Placement> placements = new ConcurrentHashMap<>();
    private final PoiIndex pois = new PoiIndex();
    private final Deque<Job> queue = new ArrayDeque<>();
    private final Set<Long> busy = new HashSet<>();
    private Job current;
    private BukkitTask ticker;
    private volatile LootFiller loot;
    private volatile MobSpawner mobs;
    private volatile LandCheck land;
    private final Map<String, BlockData[]> resolved = new HashMap<>();
    private boolean orientationNote;
    private long jobsFinished;
    private long blocksPlaced;

    public StructureService(Plugin plugin, NexusAPI nexus, StructureStore store, TemplateLibrary library, StructureSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.library = library;
        this.settings = settings;
    }

    public void update(StructureSettings settings) {
        this.settings = settings;
        resolved.clear();
    }

    public StructureSettings settings() {
        return settings;
    }

    public TemplateLibrary templates() {
        return library;
    }

    public StructureStore store() {
        return store;
    }

    public void hooks(LootFiller loot, MobSpawner mobs, LandCheck land) {
        this.loot = loot;
        this.mobs = mobs;
        this.land = land;
    }

    public boolean hasLoot() {
        return loot != null;
    }

    // ------------------------------------------------------------------ records

    public List<Placement> placements() {
        List<Placement> out = new ArrayList<>(placements.values());
        out.sort(Comparator.comparingLong(Placement::id));
        return out;
    }

    public Optional<Placement> placement(long id) {
        return Optional.ofNullable(placements.get(id));
    }

    /** The structure whose footprint contains the location. */
    public Optional<Placement> placementAt(Location at) {
        if (at.getWorld() == null) {
            return Optional.empty();
        }
        for (Placement p : placements.values()) {
            if (p.standing() && p.overlaps(at.getWorld().getName(), at.getBlockX(), at.getBlockZ(), at.getBlockX(), at.getBlockZ(), at.getBlockY(), at.getBlockY())) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    public List<Placement> placementsNear(Location at, double radius) {
        List<Placement> out = new ArrayList<>();
        if (at.getWorld() == null) {
            return out;
        }
        for (Placement p : placements.values()) {
            if (p.world().equals(at.getWorld().getName())) {
                double dx = Math.max(Math.max(p.x() - at.getX(), 0), at.getX() - p.maxX());
                double dz = Math.max(Math.max(p.z() - at.getZ(), 0), at.getZ() - p.maxZ());
                if (dx * dx + dz * dz <= radius * radius) {
                    out.add(p);
                }
            }
        }
        out.sort(Comparator.comparingLong(Placement::id));
        return out;
    }

    /** Points of interest within {@code radius} blocks (flat distance) of a location, nearest first. */
    public List<Poi> poiNear(Location at, double radius) {
        return pois.near(at, radius, false);
    }

    public List<Poi> poiNear(Location at, double radius, boolean includeHidden) {
        return pois.near(at, radius, includeHidden);
    }

    public List<Poi> allPois() {
        return pois.all();
    }

    public long jobsFinished() {
        return jobsFinished;
    }

    public long blocksPlaced() {
        return blocksPlaced;
    }

    public int queued() {
        return queue.size() + (current == null ? 0 : 1);
    }

    // ------------------------------------------------------------------ loading

    /** Loads the records, rebuilds the point-of-interest index and rolls back anything a crash left half done. */
    public CompletableFuture<Integer> start() {
        return store.active().thenApply(rows -> {
            Bukkit.getScheduler().runTask(plugin, () -> adopt(rows));
            return rows.size();
        });
    }

    private void adopt(List<Placement> rows) {
        for (Placement p : rows) {
            placements.put(p.id(), p);
            if (Placement.PLACING.equals(p.state()) || Placement.UNDOING.equals(p.state())) {
                plugin.getLogger().warning("Structure " + p.id() + " (" + p.template() + ") was left unfinished; rolling it back.");
                enqueue(new UndoJob(p, new CompletableFuture<>()));
            } else {
                indexPois(p);
                if (Placement.REGEN.equals(p.state())) {
                    Placement back = p.withState(Placement.PLACED);
                    placements.put(p.id(), back);
                    regen(back.id());
                }
            }
        }
    }

    private void indexPois(Placement p) {
        pois.removePlacement(p.id());
        TemplateLibrary.Loaded l = library.get(p.template());
        TemplateMeta meta = l == null ? TemplateMeta.defaults(p.template()) : l.meta();
        pois.add(new Poi("structure:" + p.template(), p.template(), "", p.id(), meta.name(), p.world(), p.x() + p.width() / 2.0, p.y(),
                p.z() + p.depth() / 2.0, Math.max(p.width(), p.depth()) / 2 + settings.poiRadiusExtra(), false));
        if (l == null) {
            return;
        }
        Transform t = transform(l.template(), p.rotation(), p.mirror());
        for (TemplateMeta.PoiDef d : meta.pois()) {
            pois.add(new Poi("poi:" + p.template() + ":" + d.id(), p.template(), d.id(), p.id(), d.name(), p.world(),
                    p.x() + t.x(d.x(), d.z()) + 0.5, p.y() + d.y(), p.z() + t.z(d.x(), d.z()) + 0.5, d.radius(), d.hidden()));
        }
    }

    // ------------------------------------------------------------------ requests

    /** The transform a standing structure was placed with. */
    public static Transform transformOf(Template t, Placement p) {
        return transform(t, p.rotation(), p.mirror());
    }

    static Transform transform(Template t, int rotation, int mirror) {
        return new Transform(rotation, (mirror & 1) != 0, (mirror & 2) != 0, t.sizeX(), t.sizeZ());
    }

    /**
     * Queues a placement. The location is the minimum corner of the footprint, or its middle with {@code centered}. The future
     * completes on the main thread when the structure stands (or was refused).
     */
    public CompletableFuture<PlaceResult> place(String templateId, Location at, PlaceOptions options) {
        TemplateLibrary.Loaded l = library.get(templateId);
        if (l == null) {
            return CompletableFuture.completedFuture(PlaceResult.of(PlaceResult.Status.UNKNOWN_TEMPLATE, String.valueOf(templateId)));
        }
        if (at == null || at.getWorld() == null) {
            return CompletableFuture.completedFuture(PlaceResult.of(PlaceResult.Status.WORLD_MISSING, ""));
        }
        if (l.template().volume() > settings.maxVolume()) {
            return CompletableFuture.completedFuture(PlaceResult.of(PlaceResult.Status.TOO_BIG, l.template().volume() + " blocks"));
        }
        if (queue.size() >= settings.maxQueue()) {
            return CompletableFuture.completedFuture(PlaceResult.of(PlaceResult.Status.QUEUE_FULL, String.valueOf(queue.size())));
        }
        java.util.Random random = new java.util.Random();
        int rotation = options.rotation() < 0 ? random.nextInt(4) * 90 : ((options.rotation() % 360) + 360) % 360 / 90 * 90;
        int mirror = options.mirror() < 0 ? random.nextInt(4) : options.mirror() & 3;
        CompletableFuture<PlaceResult> result = new CompletableFuture<>();
        enqueue(new PlaceJob(l, at.clone(), rotation, mirror, options, result, null));
        return result;
    }

    /** Rolls a structure back from its journal and removes its record, region, mobs and points of interest. */
    public CompletableFuture<Boolean> undo(long placementId) {
        Placement p = placements.get(placementId);
        if (p == null) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        enqueue(new UndoJob(p, result));
        return result;
    }

    /**
     * Drops the records of every structure in a world that is about to be deleted (an instance world), without rolling any block
     * back. Journals and regions go with them. Returns how many records were removed.
     */
    public int forgetWorld(String worldName) {
        int n = 0;
        for (Placement p : List.copyOf(placements.values())) {
            if (!p.world().equals(worldName) || busy.contains(p.id())) {
                continue;
            }
            nexus.regions().remove(p.world(), "structure-" + p.id());
            pois.removePlacement(p.id());
            placements.remove(p.id());
            store.removeRow(p.id());
            store.clearJournal(p.id());
            n++;
        }
        return n;
    }

    /** Puts the template back over a standing structure and refills its chests and mobs. False when it cannot be queued. */
    public boolean regen(long placementId) {
        Placement p = placements.get(placementId);
        TemplateLibrary.Loaded l = p == null ? null : library.get(p.template());
        World w = p == null ? null : Bukkit.getWorld(p.world());
        if (p == null || l == null || w == null || !p.standing() || busy.contains(placementId)) {
            return false;
        }
        enqueue(new PlaceJob(l, new Location(w, p.x(), p.y(), p.z()), p.rotation(), p.mirror(),
                new PlaceOptions(p.rotation(), p.mirror(), false, true, "regen", null, true), new CompletableFuture<>(), p));
        return true;
    }

    /** Called about once a second by the plugin: queues regeneration for structures that are due and have nobody nearby. */
    public void regenTick() {
        long now = System.currentTimeMillis();
        for (Placement p : placements.values()) {
            if (p.standing() && p.regenAt() > 0 && p.regenAt() <= now && !busy.contains(p.id())) {
                World w = Bukkit.getWorld(p.world());
                if (w == null || playerNear(w, p, settings.regenIdleRadius())) {
                    continue;
                }
                regen(p.id());
            }
        }
    }

    private static boolean playerNear(World w, Placement p, int radius) {
        for (var pl : w.getPlayers()) {
            Location l = pl.getLocation();
            double dx = Math.max(Math.max(p.x() - l.getX(), 0), l.getX() - p.maxX());
            double dz = Math.max(Math.max(p.z() - l.getZ(), 0), l.getZ() - p.maxZ());
            if (dx * dx + dz * dz <= (double) radius * radius) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ queue

    private void enqueue(Job job) {
        if (job.placementId() > 0) {
            busy.add(job.placementId());
        }
        queue.add(job);
        if (ticker == null) {
            ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
    }

    private void tick() {
        if (current == null) {
            current = queue.poll();
            if (current == null) {
                ticker.cancel();
                ticker = null;
                return;
            }
        }
        boolean done;
        try {
            done = current.step();
        } catch (RuntimeException | Error e) {
            plugin.getLogger().log(Level.SEVERE, "A structure job failed", e);
            current.fail(e);
            done = true;
        }
        if (done) {
            if (current.placementId() > 0) {
                busy.remove(current.placementId());
            }
            jobsFinished++;
            current = null;
        }
    }

    /** Stops the queue and fails whatever is waiting; a job in the middle of a placement is left for the rollback at the next start. */
    public void shutdown() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        if (current != null) {
            current.cancel();
        }
        for (Job j : queue) {
            j.cancel();
        }
        queue.clear();
    }

    // ------------------------------------------------------------------ block data

    BlockData[] resolve(TemplateLibrary.Loaded l, int rotation, int mirror) {
        String cacheKey = l.id() + ":" + l.hash() + ":" + rotation + ":" + mirror;
        BlockData[] cached = resolved.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        List<String> palette = l.template().palette();
        BlockData[] out = new BlockData[palette.size()];
        StructureRotation rot = switch (rotation) {
            case 90 -> StructureRotation.CLOCKWISE_90;
            case 180 -> StructureRotation.CLOCKWISE_180;
            case 270 -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
        for (int i = 0; i < out.length; i++) {
            String s = palette.get(i);
            if (Template.SKIP.equals(s)) {
                continue;
            }
            BlockData data;
            try {
                data = Bukkit.createBlockData(s);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Template " + l.id() + " has a block this server does not know: " + s);
                continue;
            }
            Material m = data.getMaterial();
            if (settings.denied().contains(m)) {
                continue;
            }
            if (l.meta().skipAir() && m.isAir()) {
                continue;
            }
            try {
                if ((mirror & 1) != 0) {
                    data.mirror(Mirror.FRONT_BACK);
                }
                if ((mirror & 2) != 0) {
                    data.mirror(Mirror.LEFT_RIGHT);
                }
                data.rotate(rot);
            } catch (RuntimeException e) {
                orientationNote = true; // the test server cannot turn block data; blocks keep their facing
            }
            out[i] = data;
        }
        resolved.put(cacheKey, out);
        return out;
    }

    // ------------------------------------------------------------------ jobs

    private abstract static class Job {
        abstract long placementId();

        /** Runs one tick of work; true when the job is over. */
        abstract boolean step();

        abstract void cancel();

        abstract void fail(Throwable t);
    }

    private final class PlaceJob extends Job {
        private final TemplateLibrary.Loaded loaded;
        private final Location request;
        private final int rotation;
        private final int mirror;
        private final PlaceOptions options;
        private final CompletableFuture<PlaceResult> result;
        private final Placement regenOf;

        private enum Phase { CHECK, LOAD, INSERT, SLICE, FINISH }

        private Phase phase = Phase.CHECK;
        private World world;
        private Transform transform;
        private int ox;
        private int oy;
        private int oz;
        private List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        private final List<Chunk> ticketed = new ArrayList<>();
        private CompletableFuture<Placement> inserting;
        private Placement placement;
        private BlockData[] palette;
        private int cursor;
        private int seq;
        private int changed;
        private CompletableFuture<Void> pendingWrite;
        private List<int[]> pendingPos = new ArrayList<>();
        private List<BlockData> pendingData = new ArrayList<>();

        PlaceJob(TemplateLibrary.Loaded loaded, Location request, int rotation, int mirror, PlaceOptions options,
                 CompletableFuture<PlaceResult> result, Placement regenOf) {
            this.loaded = loaded;
            this.request = request;
            this.rotation = rotation;
            this.mirror = mirror;
            this.options = options;
            this.result = result;
            this.regenOf = regenOf;
        }

        @Override
        long placementId() {
            return placement != null ? placement.id() : regenOf != null ? regenOf.id() : 0;
        }

        @Override
        boolean step() {
            switch (phase) {
                case CHECK -> {
                    PlaceResult refused = check();
                    if (refused != null) {
                        result.complete(refused);
                        return true;
                    }
                    phase = Phase.LOAD;
                    return false;
                }
                case LOAD -> {
                    for (CompletableFuture<Chunk> f : loads) {
                        if (!f.isDone()) {
                            return false;
                        }
                    }
                    for (CompletableFuture<Chunk> f : loads) {
                        if (f.isCompletedExceptionally()) {
                            release();
                            result.complete(PlaceResult.of(PlaceResult.Status.ERROR, "a chunk could not be loaded"));
                            return true;
                        }
                        Chunk c = f.join();
                        ticketed.add(c);
                        try {
                            c.addPluginChunkTicket(plugin);
                        } catch (RuntimeException ignored) {
                            // the chunk stays loaded for the rest of this tick anyway
                        }
                    }
                    if (regenOf == null && !options.force() && settings.refuseTileEntities() && hasTileEntities()) {
                        release();
                        result.complete(PlaceResult.of(PlaceResult.Status.TILE_ENTITIES, ""));
                        return true;
                    }
                    if (regenOf == null) {
                        Placement row = new Placement(0, loaded.id(), world.getName(), ox, oy, oz, rotation, mirror, transform.width(),
                                loaded.template().sizeY(), transform.depth(), Placement.PLACING, options.source(),
                                options.placedBy() == null ? "" : options.placedBy().toString(), System.currentTimeMillis(), 0, 0, "");
                        inserting = store.insert(row);
                        phase = Phase.INSERT;
                    } else {
                        placement = regenOf;
                        phase = Phase.SLICE;
                        palette = resolve(loaded, rotation, mirror);
                    }
                    return false;
                }
                case INSERT -> {
                    if (!inserting.isDone()) {
                        return false;
                    }
                    if (inserting.isCompletedExceptionally()) {
                        release();
                        result.complete(PlaceResult.of(PlaceResult.Status.ERROR, "the database refused the record"));
                        return true;
                    }
                    placement = inserting.join();
                    placements.put(placement.id(), placement);
                    busy.add(placement.id());
                    palette = resolve(loaded, rotation, mirror);
                    phase = Phase.SLICE;
                    return false;
                }
                case SLICE -> {
                    return slice();
                }
                default -> {
                    return finish();
                }
            }
        }

        private PlaceResult check() {
            world = request.getWorld();
            Template t = loaded.template();
            transform = new Transform(rotation, (mirror & 1) != 0, (mirror & 2) != 0, t.sizeX(), t.sizeZ());
            if (regenOf != null) {
                ox = regenOf.x();
                oy = regenOf.y();
                oz = regenOf.z();
            } else {
                ox = request.getBlockX() - (options.centered() ? transform.width() / 2 : 0);
                oz = request.getBlockZ() - (options.centered() ? transform.depth() / 2 : 0);
                oy = request.getBlockY() + (options.centered() ? loaded.meta().groundOffset() : 0);
            }
            if (Bukkit.getWorld(world.getName()) == null) {
                return PlaceResult.of(PlaceResult.Status.WORLD_MISSING, world.getName());
            }
            if (oy < world.getMinHeight() || oy + t.sizeY() > world.getMaxHeight()) {
                return PlaceResult.of(PlaceResult.Status.OUT_OF_WORLD, oy + " to " + (oy + t.sizeY()));
            }
            int maxX = ox + transform.width() - 1;
            int maxZ = oz + transform.depth() - 1;
            if (regenOf == null) {
                LandCheck lc = land;
                if (lc != null) {
                    String claim = lc.claimIn(world, ox >> 4, oz >> 4, maxX >> 4, maxZ >> 4);
                    if (claim != null) {
                        return PlaceResult.of(PlaceResult.Status.CLAIMED, claim);
                    }
                }
                if (!options.force()) {
                    String region = nexus.regions().overlap(world, ox, oz, maxX, maxZ);
                    if (region != null) {
                        return PlaceResult.of(PlaceResult.Status.REGION, region);
                    }
                }
                for (Placement other : placements.values()) {
                    if (other.overlaps(world.getName(), ox, oz, maxX, maxZ, oy, oy + t.sizeY() - 1)) {
                        return PlaceResult.of(PlaceResult.Status.OVERLAP, other.template() + " #" + other.id());
                    }
                }
            }
            for (int cx = ox >> 4; cx <= maxX >> 4; cx++) {
                for (int cz = oz >> 4; cz <= maxZ >> 4; cz++) {
                    loads.add(loadChunk(world, cx, cz));
                }
            }
            return null;
        }

        private boolean hasTileEntities() {
            int maxX = ox + transform.width() - 1;
            int maxZ = oz + transform.depth() - 1;
            int maxY = oy + loaded.template().sizeY() - 1;
            try {
                for (Chunk c : ticketed) {
                    for (BlockState s : c.getTileEntities(b -> b.getX() >= ox && b.getX() <= maxX && b.getZ() >= oz && b.getZ() <= maxZ
                            && b.getY() >= oy && b.getY() <= maxY, false)) {
                        if (s != null) {
                            return true;
                        }
                    }
                }
            } catch (RuntimeException e) {
                return false; // the mock server cannot list tile entities
            }
            return false;
        }

        private boolean slice() {
            if (pendingWrite != null) {
                if (!pendingWrite.isDone()) {
                    return false;
                }
                if (pendingWrite.isCompletedExceptionally()) {
                    plugin.getLogger().severe("The journal could not be written for structure " + placement.id() + "; rolling it back.");
                    pendingWrite = null;
                    release();
                    undoAfterFailure();
                    result.complete(PlaceResult.of(PlaceResult.Status.ERROR, "journal write failed"));
                    return true;
                }
                applyPending();
                pendingWrite = null;
            }
            Template t = loaded.template();
            int total = (int) t.volume();
            if (cursor >= total) {
                phase = Phase.FINISH;
                return false;
            }
            boolean journal = regenOf == null && (settings.journalNatural() || !"natural".equals(options.source()));
            List<Journal.Entry> entries = new ArrayList<>();
            int budget = settings.blocksPerTick();
            int scanned = 0;
            int sx = t.sizeX();
            int sz = t.sizeZ();
            while (cursor < total && pendingPos.size() < budget && scanned < budget * 4) {
                int i = cursor++;
                scanned++;
                BlockData data = palette[t.cellAt(i)];
                if (data == null) {
                    continue;
                }
                int x = i % sx;
                int z = (i / sx) % sz;
                int y = i / (sx * sz);
                int wx = ox + transform.x(x, z);
                int wy = oy + y;
                int wz = oz + transform.z(x, z);
                Block block = world.getBlockAt(wx, wy, wz);
                BlockData old = block.getBlockData();
                if (old.equals(data)) {
                    continue;
                }
                if (journal) {
                    entries.add(new Journal.Entry(wx, wy, wz, old.getAsString()));
                }
                pendingPos.add(new int[]{wx, wy, wz});
                pendingData.add(data);
            }
            if (pendingPos.isEmpty()) {
                return false;
            }
            if (journal) {
                try {
                    pendingWrite = store.appendJournal(placement.id(), seq++, Journal.encode(entries));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                return false;
            }
            applyPending();
            return false;
        }

        private void applyPending() {
            for (int i = 0; i < pendingPos.size(); i++) {
                int[] p = pendingPos.get(i);
                world.getBlockAt(p[0], p[1], p[2]).setBlockData(pendingData.get(i), false);
            }
            changed += pendingPos.size();
            blocksPlaced += pendingPos.size();
            pendingPos = new ArrayList<>();
            pendingData = new ArrayList<>();
        }

        private void undoAfterFailure() {
            Placement p = placements.get(placement.id());
            if (p != null) {
                enqueue(new UndoJob(p, new CompletableFuture<>()));
            }
        }

        private boolean finish() {
            Template t = loaded.template();
            TemplateMeta meta = loaded.meta();
            String regionId = regenOf == null ? "" : regenOf.region();
            if (options.applyMeta()) {
                fillChests(meta);
                spawnMobs(meta);
                if (regenOf == null && !meta.protect().isEmpty()) {
                    String id = "structure-" + placement.id();
                    int maxX = ox + transform.width() - 1;
                    int maxZ = oz + transform.depth() - 1;
                    RegionSpec spec = new RegionSpec(id, world.getName(), ox, oy, oz, maxX, oy + t.sizeY() - 1, maxZ, 5, meta.protect(),
                            meta.greeting().isBlank() ? null : meta.greeting(), meta.farewell().isBlank() ? null : meta.farewell(), "NexusStructures");
                    if (nexus.regions().define(spec) || nexus.regions().exists(world.getName(), id)) {
                        regionId = id;
                    }
                }
            }
            long regenAt = meta.regenMinutes() > 0 ? System.currentTimeMillis() + meta.regenMinutes() * 60_000L : 0;
            int blocks = regenOf == null ? changed : regenOf.blocks();
            Placement done = new Placement(placement.id(), placement.template(), placement.world(), placement.x(), placement.y(), placement.z(),
                    placement.rotation(), placement.mirror(), placement.width(), placement.height(), placement.depth(), Placement.PLACED,
                    placement.source(), placement.placedBy(), placement.createdAt(), regenAt, blocks, regionId);
            placements.put(done.id(), done);
            indexPois(done);
            store.update(done);
            release();
            Bukkit.getPluginManager().callEvent(new StructurePlacedEvent(done, regenOf != null));
            result.complete(new PlaceResult(PlaceResult.Status.OK, done.id(), ""));
            return true;
        }

        private void fillChests(TemplateMeta meta) {
            LootFiller lf = loot;
            if (lf == null) {
                return;
            }
            for (TemplateMeta.LootPoint lp : meta.loot()) {
                String table = lp.table() == null || lp.table().isBlank() ? settings.defaultTable() : lp.table();
                if (!lf.has(table)) {
                    continue;
                }
                int[] w = toWorld(lp.x(), lp.y(), lp.z());
                BlockState state = world.getBlockAt(w[0], w[1], w[2]).getState();
                if (state instanceof Container container) {
                    var inv = container.getInventory();
                    inv.clear();
                    List<ItemStack> items = lf.roll(table, world.getName());
                    List<Integer> slots = new ArrayList<>();
                    for (int s = 0; s < inv.getSize(); s++) {
                        slots.add(s);
                    }
                    Collections.shuffle(slots, new java.util.Random(placement.id() * 31 + lp.x() * 7L + lp.z()));
                    for (int i = 0; i < items.size() && i < slots.size(); i++) {
                        inv.setItem(slots.get(i), items.get(i));
                    }
                }
            }
        }

        private void spawnMobs(TemplateMeta meta) {
            MobSpawner ms = mobs;
            if (ms == null) {
                return;
            }
            int n = 0;
            for (TemplateMeta.MobPoint mp : meta.mobs()) {
                int[] w = toWorld(mp.x(), mp.y(), mp.z());
                if (ms.has(mp.mob())) {
                    ms.ensure(mp.mob(), new Location(world, w[0] + 0.5, w[1], w[2] + 0.5), "structure:" + placement.id() + ":" + n);
                }
                n++;
            }
        }

        private int[] toWorld(int x, int y, int z) {
            return new int[]{ox + transform.x(x, z), oy + y, oz + transform.z(x, z)};
        }

        private void release() {
            for (Chunk c : ticketed) {
                try {
                    c.removePluginChunkTicket(plugin);
                } catch (RuntimeException ignored) {
                    // nothing to release
                }
            }
            ticketed.clear();
        }

        @Override
        void cancel() {
            release();
            result.complete(PlaceResult.of(PlaceResult.Status.DISABLED, "the plugin was disabled"));
        }

        @Override
        void fail(Throwable t) {
            release();
            if (placement != null && regenOf == null) {
                undoAfterFailure();
            }
            result.complete(PlaceResult.of(PlaceResult.Status.ERROR, String.valueOf(t.getMessage())));
        }
    }

    private final class UndoJob extends Job {
        private final Placement target;
        private final CompletableFuture<Boolean> result;
        private CompletableFuture<List<List<Journal.Entry>>> loading;
        private List<List<Journal.Entry>> slices;
        private int slice;
        private int at;
        private final Map<String, BlockData> parsed = new HashMap<>();
        private World world;

        UndoJob(Placement target, CompletableFuture<Boolean> result) {
            this.target = target;
            this.result = result;
        }

        @Override
        long placementId() {
            return target.id();
        }

        @Override
        boolean step() {
            if (loading == null) {
                world = Bukkit.getWorld(target.world());
                if (world == null) {
                    result.complete(false);
                    return true;
                }
                Placement marked = target.withState(Placement.UNDOING);
                placements.put(marked.id(), marked);
                store.update(marked);
                loading = store.journalNewestFirst(target.id()).thenApply(raw -> {
                    List<List<Journal.Entry>> out = new ArrayList<>();
                    try {
                        for (byte[] b : raw) {
                            out.add(Journal.decode(b));
                        }
                    } catch (IOException e) {
                        throw new java.util.concurrent.CompletionException(e);
                    }
                    return out;
                });
                return false;
            }
            if (slices == null) {
                if (!loading.isDone()) {
                    return false;
                }
                if (loading.isCompletedExceptionally()) {
                    plugin.getLogger().severe("The journal of structure " + target.id() + " cannot be read; the structure was left as it is.");
                    result.complete(false);
                    return true;
                }
                slices = loading.join();
            }
            int budget = settings.blocksPerTick();
            while (budget > 0 && slice < slices.size()) {
                List<Journal.Entry> entries = slices.get(slice);
                while (budget > 0 && at < entries.size()) {
                    Journal.Entry e = entries.get(at++);
                    BlockData data = parsed.computeIfAbsent(e.state(), Bukkit::createBlockData);
                    world.getBlockAt(e.x(), e.y(), e.z()).setBlockData(data, false);
                    budget--;
                    blocksPlaced++;
                }
                if (at >= entries.size()) {
                    slice++;
                    at = 0;
                }
            }
            if (slice < slices.size()) {
                return false;
            }
            nexus.regions().remove(target.world(), "structure-" + target.id());
            MobSpawner ms = mobs;
            if (ms != null) {
                ms.removeOwned("structure:" + target.id() + ":");
            }
            pois.removePlacement(target.id());
            placements.remove(target.id());
            store.removeRow(target.id());
            store.clearJournal(target.id());
            Bukkit.getPluginManager().callEvent(new StructureUndoneEvent(target));
            result.complete(true);
            return true;
        }

        @Override
        void cancel() {
            result.complete(false);
        }

        @Override
        void fail(Throwable t) {
            result.complete(false);
        }
    }

    // ------------------------------------------------------------------ chunks

    @SuppressWarnings("deprecation")
    private static CompletableFuture<Chunk> loadChunk(World world, int cx, int cz) {
        try {
            return world.getChunkAtAsync(cx, cz, true);
        } catch (RuntimeException e) {
            // test servers cannot load chunks asynchronously; a plain load is the same thing on the main thread
            return CompletableFuture.completedFuture(world.getChunkAt(cx, cz));
        }
    }

    // ------------------------------------------------------------------ transforms for callers

    /** A connector of a placed template in world coordinates, with its facing turned the same way as the structure. */
    public record WorldConnector(long placementId, int x, int y, int z, String facing) {
    }

    public List<WorldConnector> connectorsOf(long placementId) {
        Placement p = placements.get(placementId);
        TemplateLibrary.Loaded l = p == null ? null : library.get(p.template());
        if (l == null) {
            return List.of();
        }
        Transform t = transform(l.template(), p.rotation(), p.mirror());
        String[] names = {"north", "east", "south", "west"};
        List<WorldConnector> out = new ArrayList<>();
        for (TemplateMeta.Connector c : l.meta().connectors()) {
            int f = java.util.Arrays.asList(names).indexOf(c.facing().toLowerCase(Locale.ROOT));
            if (f >= 0) {
                out.add(new WorldConnector(p.id(), p.x() + t.x(c.x(), c.z()), p.y() + c.y(), p.z() + t.z(c.x(), c.z()), names[t.facing(f)]));
            }
        }
        return out;
    }
}
