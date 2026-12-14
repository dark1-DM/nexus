package dev.nexus.farming;

import java.util.UUID;

/** One tracked crop block. Growth is progress in milliseconds of full-speed growing, topped up from the clock. */
public final class Plot {

    public final long id;
    public final String world;
    public final int x;
    public final int y;
    public final int z;
    public final String crop;
    public final UUID owner;
    public final long plantedAt;
    public double progress;
    public long lastUpdate;
    public double fertSpeed;
    public int fertQuality;
    public double fertYield;
    public boolean dirty;

    public Plot(long id, String world, int x, int y, int z, String crop, UUID owner, long plantedAt, double progress, long lastUpdate,
                double fertSpeed, int fertQuality, double fertYield) {
        this.id = id;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.crop = crop;
        this.owner = owner;
        this.plantedAt = plantedAt;
        this.progress = progress;
        this.lastUpdate = lastUpdate;
        this.fertSpeed = fertSpeed;
        this.fertQuality = fertQuality;
        this.fertYield = fertYield;
    }

    public String key() {
        return key(world, x, y, z);
    }

    public static String key(String world, int x, int y, int z) {
        return world + ':' + x + ':' + y + ':' + z;
    }

    public static long chunkKey(int x, int z) {
        return ((long) (x >> 4) << 32) | ((z >> 4) & 0xFFFFFFFFL);
    }
}
