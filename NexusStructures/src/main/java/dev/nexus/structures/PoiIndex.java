package dev.nexus.structures;

import org.bukkit.Location;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Points of interest bucketed by chunk, so a lookup around a player touches only a few lists. */
final class PoiIndex {

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Map<String, Map<Long, List<Poi>>> byWorld = new HashMap<>();
    private final Map<Long, List<Poi>> byPlacement = new HashMap<>();

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    void add(Poi poi) {
        lock.writeLock().lock();
        try {
            byWorld.computeIfAbsent(poi.world(), w -> new HashMap<>())
                    .computeIfAbsent(key((int) Math.floor(poi.x()) >> 4, (int) Math.floor(poi.z()) >> 4), k -> new ArrayList<>()).add(poi);
            byPlacement.computeIfAbsent(poi.placementId(), k -> new ArrayList<>()).add(poi);
        } finally {
            lock.writeLock().unlock();
        }
    }

    void removePlacement(long placementId) {
        lock.writeLock().lock();
        try {
            List<Poi> list = byPlacement.remove(placementId);
            if (list == null) {
                return;
            }
            for (Poi p : list) {
                Map<Long, List<Poi>> chunks = byWorld.get(p.world());
                if (chunks != null) {
                    List<Poi> bucket = chunks.get(key((int) Math.floor(p.x()) >> 4, (int) Math.floor(p.z()) >> 4));
                    if (bucket != null) {
                        bucket.remove(p);
                    }
                }
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    void clear() {
        lock.writeLock().lock();
        try {
            byWorld.clear();
            byPlacement.clear();
        } finally {
            lock.writeLock().unlock();
        }
    }

    List<Poi> near(Location at, double radius, boolean includeHidden) {
        if (at.getWorld() == null) {
            return List.of();
        }
        double r2 = radius * radius;
        int minCx = (int) Math.floor(at.getX() - radius) >> 4;
        int maxCx = (int) Math.floor(at.getX() + radius) >> 4;
        int minCz = (int) Math.floor(at.getZ() - radius) >> 4;
        int maxCz = (int) Math.floor(at.getZ() + radius) >> 4;
        List<Poi> out = new ArrayList<>();
        lock.readLock().lock();
        try {
            Map<Long, List<Poi>> chunks = byWorld.get(at.getWorld().getName());
            if (chunks == null) {
                return List.of();
            }
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    List<Poi> bucket = chunks.get(key(cx, cz));
                    if (bucket == null) {
                        continue;
                    }
                    for (Poi p : bucket) {
                        if ((includeHidden || !p.hidden()) && p.distanceSquaredXZ(at.getX(), at.getZ()) <= r2) {
                            out.add(p);
                        }
                    }
                }
            }
        } finally {
            lock.readLock().unlock();
        }
        out.sort(Comparator.comparingDouble(p -> p.distanceSquaredXZ(at.getX(), at.getZ())));
        return out;
    }

    List<Poi> all() {
        lock.readLock().lock();
        try {
            List<Poi> out = new ArrayList<>();
            byPlacement.values().forEach(out::addAll);
            return out;
        } finally {
            lock.readLock().unlock();
        }
    }
}
