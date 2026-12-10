package dev.nexus.mobs;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Random;

/** Spawns custom mobs around players according to each definition's spawn rule. One attempt per rule and player per run. */
public final class NaturalSpawns implements Runnable {

    private final MobService mobs;
    private final Random random;

    public NaturalSpawns(MobService mobs, Random random) {
        this.mobs = mobs;
        this.random = random;
    }

    @Override
    public void run() {
        if (!mobs.settings().naturalEnabled()) {
            return;
        }
        for (World w : Bukkit.getWorlds()) {
            for (Player p : w.getPlayers()) {
                if (p.getGameMode() == GameMode.SPECTATOR) {
                    continue;
                }
                for (MobDefinition def : mobs.definitions().values()) {
                    if (def.spawn().enabled()) {
                        attempt(def, p);
                    }
                }
            }
        }
    }

    /** Returns true when a mob was spawned. Visible for tests. */
    public boolean attempt(MobDefinition def, Player p) {
        MobDefinition.SpawnRule r = def.spawn();
        World w = p.getWorld();
        if (!r.worlds().isEmpty() && !r.worlds().contains(w.getName().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (!timeOk(r.time(), w.getTime())) {
            return false;
        }
        if (random.nextDouble() >= r.chance()) {
            return false;
        }
        int nearby = 0;
        for (TrackedMob t : mobs.all()) {
            var e = Bukkit.getEntity(t.entity());
            if (e != null && t.def() == def && e.getWorld().equals(w) && e.getLocation().distanceSquared(p.getLocation()) < 64 * 64) {
                nearby++;
            }
        }
        if (nearby >= r.maxNearby()) {
            return false;
        }
        for (int tries = 0; tries < 8; tries++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double dist = r.minDistance() + random.nextDouble() * Math.max(1, r.maxDistance() - r.minDistance());
            int x = (int) Math.floor(p.getLocation().getX() + Math.cos(angle) * dist);
            int z = (int) Math.floor(p.getLocation().getZ() + Math.sin(angle) * dist);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Location spot = findSpot(w, x, p.getLocation().getBlockY() + random.nextInt(17) - 8, z, r);
            if (spot == null) {
                continue;
            }
            if (!r.biomes().isEmpty()) {
                String biome = spot.getBlock().getBiome().getKey().toString().toLowerCase(Locale.ROOT);
                String shortName = spot.getBlock().getBiome().getKey().getKey().toLowerCase(Locale.ROOT);
                if (!r.biomes().contains(biome) && !r.biomes().contains(shortName)) {
                    continue;
                }
            }
            return mobs.spawn(def, spot, TrackedMob.Source.NATURAL, null).ok();
        }
        return false;
    }

    static boolean timeOk(String rule, long time) {
        long t = time % 24000;
        return switch (rule) {
            case "day" -> t < 12300 || t > 23850;
            case "night" -> t >= 12300 && t <= 23850;
            default -> true;
        };
    }

    private static Location findSpot(World w, int x, int startY, int z, MobDefinition.SpawnRule r) {
        int y = Math.max(r.minY(), Math.min(r.maxY(), startY));
        for (int i = 0; i < 14; i++) {
            int yy = y - i;
            if (yy < r.minY() || yy < w.getMinHeight() + 1) {
                break;
            }
            Block floor = w.getBlockAt(x, yy - 1, z);
            Block feet = w.getBlockAt(x, yy, z);
            Block head = w.getBlockAt(x, yy + 1, z);
            if (floor.getType().isSolid() && feet.isPassable() && !feet.isLiquid() && head.isPassable() && !head.isLiquid() && yy <= r.maxY()
                    && feet.getLightLevel() <= r.maxLight()) {
                return new Location(w, x + 0.5, yy, z + 0.5);
            }
        }
        return null;
    }
}
