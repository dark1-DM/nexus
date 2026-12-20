package dev.nexus.world.region;

import dev.nexus.core.region.RegionInfo;
import dev.nexus.core.region.RegionProvider;
import dev.nexus.core.region.RegionSpec;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * All regions of this server. Changes happen on the main thread; each change rebuilds the world's immutable
 * {@link RegionIndex} and writes the world's file on a background thread (in order). Lookups read the current index,
 * so they are safe from any thread.
 */
public final class RegionManager implements RegionProvider {

    /** What a change returned. */
    public enum Result { OK, INVALID_ID, EXISTS, NOT_FOUND, NO_WORLD, CYCLE, PARENT_WORLD, INVALID }

    private final RegionStore store;
    private final Logger log;
    private final java.util.function.Predicate<Player> bypassAll;
    private final java.util.function.BiPredicate<Player, RegionFlag> bypassFlag;
    private final Map<String, Map<String, Region>> worlds = new LinkedHashMap<>();
    private final Map<String, RegionIndex> indexes = new ConcurrentHashMap<>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NexusWorld-writer");
        t.setDaemon(true);
        return t;
    });

    public RegionManager(RegionStore store, Logger log, java.util.function.Predicate<Player> bypassAll,
                         java.util.function.BiPredicate<Player, RegionFlag> bypassFlag) {
        this.store = store;
        this.log = log;
        this.bypassAll = bypassAll;
        this.bypassFlag = bypassFlag;
    }

    // ------------------------------------------------------------------ loading

    /** (Re)reads every world file. */
    public void load() {
        worlds.clear();
        indexes.clear();
        store.loadAll().forEach((world, list) -> {
            Map<String, Region> map = new LinkedHashMap<>();
            for (Region r : list) {
                map.put(r.id(), r);
            }
            worlds.put(world, map);
            linkParents(world);
            reindex(world);
        });
    }

    private void linkParents(String world) {
        Map<String, Region> map = worlds.getOrDefault(world, Map.of());
        for (Region r : map.values()) {
            Region p = r.parentId() == null ? null : map.get(r.parentId());
            if (r.parentId() != null && (p == null || createsCycle(r, p))) {
                log.warning("Region " + world + "/" + r.id() + ": parent '" + r.parentId() + "' is missing or makes a loop; ignored");
                p = null;
            }
            r.parent(p);
        }
    }

    private void reindex(String world) {
        Map<String, Region> map = worlds.get(world);
        if (map == null || map.isEmpty()) {
            indexes.remove(world);
        } else {
            indexes.put(world, RegionIndex.build(List.copyOf(map.values())));
        }
    }

    private void changed(String world) {
        reindex(world);
        Map<String, Region> map = worlds.getOrDefault(world, Map.of());
        String text = RegionStore.serialize(List.copyOf(map.values()));
        writer.execute(() -> {
            try {
                store.write(world, text);
            } catch (IOException e) {
                log.log(Level.SEVERE, "Could not save the regions of " + world, e);
            }
        });
    }

    /** Waits for pending file writes (on disable and in tests). */
    public boolean flush(long millis) {
        java.util.concurrent.CompletableFuture<Void> done = new java.util.concurrent.CompletableFuture<>();
        writer.execute(() -> done.complete(null));
        try {
            done.get(millis, TimeUnit.MILLISECONDS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void shutdown() {
        flush(10_000);
        writer.shutdown();
    }

    // ------------------------------------------------------------------ reading

    public Optional<Region> get(String world, String id) {
        Map<String, Region> map = worlds.get(world);
        return map == null || id == null ? Optional.empty() : Optional.ofNullable(map.get(id.toLowerCase(Locale.ROOT)));
    }

    public List<Region> all() {
        List<Region> out = new ArrayList<>();
        worlds.values().forEach(m -> out.addAll(m.values()));
        out.sort(Comparator.comparing(Region::world).thenComparing(Region::id));
        return out;
    }

    public List<Region> inWorld(String world) {
        List<Region> out = new ArrayList<>(worlds.getOrDefault(world, Map.of()).values());
        out.sort(Comparator.comparing(Region::id));
        return out;
    }

    public int count() {
        return worlds.values().stream().mapToInt(Map::size).sum();
    }

    public RegionIndex index(String world) {
        return indexes.getOrDefault(world, RegionIndex.EMPTY);
    }

    public List<Region> at(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return List.of();
        }
        return index(loc.getWorld().getName()).at(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    /**
     * The flag at a location: the first region (highest priority) that sets it, directly or through its parents.
     * Members bypass member flags of the deciding region; players with bypass permissions bypass player flags.
     */
    public Optional<Boolean> query(Location loc, RegionFlag flag, Player player) {
        List<Region> regions = at(loc);
        if (regions.isEmpty()) {
            return Optional.empty();
        }
        if (player != null && flag.playerFlag() && (bypassAll.test(player) || bypassFlag.test(player, flag))) {
            return Optional.of(true);
        }
        for (Region r : regions) {
            Boolean v = r.flagInherited(flag);
            if (v == null) {
                continue;
            }
            if (!v && player != null && flag.memberBypass() && r.isMember(player.getUniqueId())) {
                return Optional.of(true);
            }
            return Optional.of(v);
        }
        return Optional.empty();
    }

    /** True unless a region denies the flag here (for this player). */
    public boolean allows(Location loc, RegionFlag flag, Player player) {
        return query(loc, flag, player).orElse(true);
    }

    // ------------------------------------------------------------------ changes

    public Result create(String id, String world, Shape shape, String createdBy) {
        String valid = Region.validId(id);
        if (valid == null || (shape instanceof Shape.Global) != Region.GLOBAL.equals(valid)) {
            return Result.INVALID_ID;
        }
        Map<String, Region> map = worlds.computeIfAbsent(world, w -> new LinkedHashMap<>());
        if (map.containsKey(valid)) {
            return Result.EXISTS;
        }
        Region r = new Region(valid, world, shape);
        r.createdBy(createdBy);
        map.put(valid, r);
        changed(world);
        return Result.OK;
    }

    /** Adds a region read from elsewhere (importer); replaces an existing one when {@code overwrite}. */
    public Result put(Region region, boolean overwrite) {
        Map<String, Region> map = worlds.computeIfAbsent(region.world(), w -> new LinkedHashMap<>());
        if (map.containsKey(region.id()) && !overwrite) {
            return Result.EXISTS;
        }
        map.put(region.id(), region);
        linkParents(region.world());
        changed(region.world());
        return Result.OK;
    }

    /** Adds many regions of one world at once (parents may come after their children). Returns how many were added. */
    public int putAll(String world, List<Region> list, boolean overwrite) {
        Map<String, Region> map = worlds.computeIfAbsent(world, w -> new LinkedHashMap<>());
        int added = 0;
        for (Region r : list) {
            if (!map.containsKey(r.id()) || overwrite) {
                map.put(r.id(), r);
                added++;
            }
        }
        if (added > 0) {
            linkParents(world);
            changed(world);
        }
        return added;
    }

    public Result redefine(Region region, Shape shape) {
        if (region.isGlobal() || shape instanceof Shape.Global) {
            return Result.INVALID;
        }
        region.shape(shape);
        changed(region.world());
        return Result.OK;
    }

    public Result remove(Region region) {
        Map<String, Region> map = worlds.get(region.world());
        if (map == null || map.remove(region.id()) == null) {
            return Result.NOT_FOUND;
        }
        for (Region child : map.values()) {
            if (child.parent() == region) {
                child.parent(null);
            }
        }
        changed(region.world());
        return Result.OK;
    }

    public void setFlag(Region region, RegionFlag flag, Boolean value) {
        region.flag(flag, value);
        changed(region.world());
    }

    public void setPriority(Region region, int priority) {
        region.priority(priority);
        changed(region.world());
    }

    public Result setParent(Region region, Region parent) {
        if (parent != null) {
            if (!parent.world().equals(region.world())) {
                return Result.PARENT_WORLD;
            }
            if (createsCycle(region, parent)) {
                return Result.CYCLE;
            }
        }
        region.parent(parent);
        changed(region.world());
        return Result.OK;
    }

    private static boolean createsCycle(Region child, Region parent) {
        Set<Region> seen = new HashSet<>();
        Region r = parent;
        while (r != null) {
            if (r == child || !seen.add(r)) {
                return true;
            }
            r = r.parent();
        }
        return false;
    }

    public boolean addMember(Region region, UUID uuid, boolean owner) {
        boolean added = owner ? region.ownersMutable().add(uuid) : region.membersMutable().add(uuid);
        if (added) {
            changed(region.world());
        }
        return added;
    }

    public boolean removeMember(Region region, UUID uuid, boolean owner) {
        boolean removed = owner ? region.ownersMutable().remove(uuid) : region.membersMutable().remove(uuid);
        if (removed) {
            changed(region.world());
        }
        return removed;
    }

    public void setGreeting(Region region, String text) {
        region.greeting(text);
        changed(region.world());
    }

    public void setFarewell(Region region, String text) {
        region.farewell(text);
        changed(region.world());
    }

    public void setBlockedCommands(Region region, List<String> commands) {
        region.blockedCommands(commands);
        changed(region.world());
    }

    // ------------------------------------------------------------------ RegionProvider (published to other plugins)

    @Override
    public String name() {
        return "NexusWorld";
    }

    @Override
    public List<RegionInfo> regionsAt(Location location) {
        return at(location).stream().map(r -> new RegionInfo(r.id(), r.world(), r.priority(), r.parentId())).toList();
    }

    @Override
    public Optional<Boolean> state(Location location, String flag, Player player) {
        RegionFlag f = RegionFlag.of(flag);
        return f == null ? Optional.empty() : query(location, f, player);
    }

    @Override
    public String overlap(World world, int minX, int minZ, int maxX, int maxZ) {
        Region r = index(world.getName()).overlap(minX, minZ, maxX, maxZ);
        return r == null ? null : r.id();
    }

    @Override
    public boolean exists(String world, String id) {
        return get(world, id).isPresent();
    }

    @Override
    public boolean define(RegionSpec spec) {
        if (exists(spec.world(), spec.id())) {
            return false;
        }
        Shape shape = Shape.Cuboid.of(spec.minX(), spec.minY(), spec.minZ(), spec.maxX(), spec.maxY(), spec.maxZ());
        if (create(spec.id(), spec.world(), shape, spec.createdBy()) != Result.OK) {
            return false;
        }
        Region r = get(spec.world(), spec.id()).orElseThrow();
        r.priority(spec.priority());
        if (spec.flags() != null) {
            spec.flags().forEach((k, v) -> {
                RegionFlag f = RegionFlag.of(k);
                if (f != null) {
                    r.flag(f, v);
                }
            });
        }
        r.greeting(spec.greeting());
        r.farewell(spec.farewell());
        changed(spec.world());
        return true;
    }

    @Override
    public boolean remove(String world, String id) {
        return get(world, id).map(r -> remove(r) == Result.OK).orElse(false);
    }

    /** Worlds that have regions. */
    public Collection<String> worlds() {
        return List.copyOf(worlds.keySet());
    }
}
