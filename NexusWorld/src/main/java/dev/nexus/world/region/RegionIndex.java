package dev.nexus.world.region;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Regions of one world, indexed by chunk: a lookup only tests the regions whose bounding box touches the queried
 * chunk (plus the few very large regions and the global region). Immutable; {@link RegionManager} builds a new index
 * after every change, so readers on other threads (placeholders) always see a consistent snapshot.
 */
public final class RegionIndex {

    /** Regions covering more chunks than this are kept in a short list instead of in every chunk. */
    static final int LARGE_REGION_CHUNKS = 4096;

    /** Highest priority first; among equals the smaller region first (the more specific one). */
    static final Comparator<Region> ORDER = Comparator.comparingInt((Region r) -> -r.priority())
            .thenComparingLong(r -> r.shape().volume())
            .thenComparing(Region::id);

    private final Map<Long, Region[]> byChunk;
    private final Region[] large;
    private final Region global;
    private final int size;

    private RegionIndex(Map<Long, Region[]> byChunk, Region[] large, Region global, int size) {
        this.byChunk = byChunk;
        this.large = large;
        this.global = global;
        this.size = size;
    }

    public static final RegionIndex EMPTY = new RegionIndex(Map.of(), new Region[0], null, 0);

    public static RegionIndex build(Collection<Region> regions) {
        Map<Long, List<Region>> chunks = new HashMap<>();
        List<Region> large = new ArrayList<>();
        Region global = null;
        for (Region r : regions) {
            if (r.isGlobal()) {
                global = r;
                continue;
            }
            Shape s = r.shape();
            int cx1 = s.minX() >> 4;
            int cz1 = s.minZ() >> 4;
            int cx2 = s.maxX() >> 4;
            int cz2 = s.maxZ() >> 4;
            long count = (long) (cx2 - cx1 + 1) * (cz2 - cz1 + 1);
            if (count > LARGE_REGION_CHUNKS) {
                large.add(r);
                continue;
            }
            for (int cx = cx1; cx <= cx2; cx++) {
                for (int cz = cz1; cz <= cz2; cz++) {
                    chunks.computeIfAbsent(key(cx, cz), k -> new ArrayList<>(2)).add(r);
                }
            }
        }
        Map<Long, Region[]> frozen = new HashMap<>(chunks.size() * 2);
        chunks.forEach((k, list) -> {
            list.sort(ORDER);
            frozen.put(k, list.toArray(new Region[0]));
        });
        large.sort(ORDER);
        return new RegionIndex(frozen, large.toArray(new Region[0]), global, regions.size());
    }

    public static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
    }

    /** Regions containing the block, highest priority first; the global region (if any) last. */
    public List<Region> at(int x, int y, int z) {
        Region[] inChunk = byChunk.get(key(x >> 4, z >> 4));
        List<Region> out = new ArrayList<>(4);
        if (inChunk != null) {
            for (Region r : inChunk) {
                if (r.contains(x, y, z)) {
                    out.add(r);
                }
            }
        }
        if (large.length > 0) {
            for (Region r : large) {
                if (r.contains(x, y, z)) {
                    out.add(r);
                }
            }
            if (inChunk != null && !out.isEmpty()) {
                out.sort(ORDER);
            }
        }
        if (global != null) {
            out.add(global);
        }
        return out;
    }

    /** Number of regions tested for a block in this chunk (for /region debug and tests). */
    public int candidates(int chunkX, int chunkZ) {
        Region[] inChunk = byChunk.get(key(chunkX, chunkZ));
        return (inChunk == null ? 0 : inChunk.length) + large.length;
    }

    /** The first non-global region whose columns touch the block area, or null. */
    public Region overlap(int minX, int minZ, int maxX, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                Region[] inChunk = byChunk.get(key(cx, cz));
                if (inChunk == null) {
                    continue;
                }
                for (Region r : inChunk) {
                    if (touches(r, minX, minZ, maxX, maxZ)) {
                        return r;
                    }
                }
            }
        }
        for (Region r : large) {
            if (touches(r, minX, minZ, maxX, maxZ)) {
                return r;
            }
        }
        return null;
    }

    private static boolean touches(Region r, int minX, int minZ, int maxX, int maxZ) {
        if (!r.shape().touchesColumns(minX, minZ, maxX, maxZ)) {
            return false;
        }
        if (r.shape() instanceof Shape.Polygon poly) {
            // Any column of the area inside the polygon, or any polygon point inside the area.
            for (int[] p : poly.points()) {
                if (p[0] >= minX && p[0] <= maxX && p[1] >= minZ && p[1] <= maxZ) {
                    return true;
                }
            }
            int x1 = Math.max(minX, poly.minX());
            int x2 = Math.min(maxX, poly.maxX());
            int z1 = Math.max(minZ, poly.minZ());
            int z2 = Math.min(maxZ, poly.maxZ());
            long cells = (long) (x2 - x1 + 1) * (z2 - z1 + 1);
            int step = cells > 65536 ? 4 : 1;
            for (int x = x1; x <= x2; x += step) {
                for (int z = z1; z <= z2; z += step) {
                    if (poly.containsColumn(x, z)) {
                        return true;
                    }
                }
            }
            return false;
        }
        return true;
    }

    public int size() {
        return size;
    }
}
