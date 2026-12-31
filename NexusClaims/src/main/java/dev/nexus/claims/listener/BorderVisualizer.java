package dev.nexus.claims.listener;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Draws claim borders with particles near a player for a few seconds (/claim show). */
public final class BorderVisualizer {

    private static final int RANGE = 3;

    private final NexusClaims plugin;
    private final Map<UUID, BukkitTask> tasks = new HashMap<>();

    public BorderVisualizer(NexusClaims plugin) {
        this.plugin = plugin;
    }

    public void show(Player player) {
        stop(player.getUniqueId());
        int[] left = {plugin.claims().settings().showSeconds() * 2};
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || left[0]-- <= 0) {
                stop(player.getUniqueId());
                return;
            }
            draw(player);
        }, 0L, 10L);
        tasks.put(player.getUniqueId(), task);
    }

    public boolean isShowing(UUID uuid) {
        return tasks.containsKey(uuid);
    }

    public void stop(UUID uuid) {
        BukkitTask t = tasks.remove(uuid);
        if (t != null) {
            t.cancel();
        }
    }

    public void stopAll() {
        tasks.values().forEach(BukkitTask::cancel);
        tasks.clear();
    }

    /** Edges between a claimed chunk and a chunk not in the same claim, within RANGE chunks of the player. */
    void draw(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        ChunkPos center = ChunkPos.of(loc);
        Particle particle = plugin.claims().settings().borderParticle();
        double y = loc.getY() + 1.0;
        for (int dx = -RANGE; dx <= RANGE; dx++) {
            for (int dz = -RANGE; dz <= RANGE; dz++) {
                ChunkPos pos = center.offset(dx, dz);
                Claim c = plugin.claims().claimAt(pos);
                if (c == null) {
                    continue;
                }
                int bx = pos.x() << 4;
                int bz = pos.z() << 4;
                if (plugin.claims().claimAt(pos.offset(0, -1)) != c) {
                    line(player, world, particle, bx, bz, 1, 0, y);
                }
                if (plugin.claims().claimAt(pos.offset(0, 1)) != c) {
                    line(player, world, particle, bx, bz + 16, 1, 0, y);
                }
                if (plugin.claims().claimAt(pos.offset(-1, 0)) != c) {
                    line(player, world, particle, bx, bz, 0, 1, y);
                }
                if (plugin.claims().claimAt(pos.offset(1, 0)) != c) {
                    line(player, world, particle, bx + 16, bz, 0, 1, y);
                }
            }
        }
    }

    /** The four sides of one chunk. */
    void outline(Player player, ChunkPos pos, Particle particle) {
        World world = player.getWorld();
        double y = player.getLocation().getY() + 1.0;
        int bx = pos.x() << 4;
        int bz = pos.z() << 4;
        line(player, world, particle, bx, bz, 1, 0, y);
        line(player, world, particle, bx, bz + 16, 1, 0, y);
        line(player, world, particle, bx, bz, 0, 1, y);
        line(player, world, particle, bx + 16, bz, 0, 1, y);
    }

    private static void line(Player p, World w, Particle particle, int x, int z, int stepX, int stepZ, double y) {
        for (int i = 0; i <= 16; i += 2) {
            Location at = new Location(w, x + stepX * i, y, z + stepZ * i);
            p.spawnParticle(particle, at, 1, 0, 0, 0, 0);
            p.spawnParticle(particle, at.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
        }
    }
}
