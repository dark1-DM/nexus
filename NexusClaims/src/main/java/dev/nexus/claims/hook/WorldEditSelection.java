package dev.nexus.claims.hook;

import dev.nexus.claims.ChunkPos;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads a player's WorldEdit (or FastAsyncWorldEdit) selection through reflection, so NexusClaims runs without
 * WorldEdit. Only the selection's bounding box is used: every chunk it touches is part of the area.
 */
public final class WorldEditSelection {

    /** Why no area could be read. */
    public enum Problem { NOT_INSTALLED, NO_SELECTION }

    /** The chunks under a selection, or the reason there are none. */
    public record Area(World world, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ, Problem problem) {

        public long chunkCount() {
            return (long) (maxChunkX - minChunkX + 1) * (maxChunkZ - minChunkZ + 1);
        }

        public List<ChunkPos> chunks() {
            List<ChunkPos> out = new ArrayList<>();
            for (int x = minChunkX; x <= maxChunkX; x++) {
                for (int z = minChunkZ; z <= maxChunkZ; z++) {
                    out.add(new ChunkPos(world.getName(), x, z));
                }
            }
            return out;
        }

        static Area problem(Problem p) {
            return new Area(null, 0, 0, -1, -1, p);
        }
    }

    private WorldEditSelection() {
    }

    /** The plugin names WorldEdit is installed under (FastAsyncWorldEdit keeps WorldEdit's API). */
    private static Plugin plugin(org.bukkit.Server server) {
        for (String name : new String[]{"WorldEdit", "FastAsyncWorldEdit"}) {
            Plugin p = server.getPluginManager().getPlugin(name);
            if (p != null && p.isEnabled()) {
                return p;
            }
        }
        return null;
    }

    public static boolean available(org.bukkit.Server server) {
        return plugin(server) != null;
    }

    /** The player's current selection, in the world they made it in. */
    public static Area of(Player player) {
        Plugin we = plugin(player.getServer());
        if (we == null) {
            return Area.problem(Problem.NOT_INSTALLED);
        }
        try {
            Object session = we.getClass().getMethod("getSession", Player.class).invoke(we, player);
            Object weWorld = session.getClass().getMethod("getSelectionWorld").invoke(session);
            if (weWorld == null) {
                return Area.problem(Problem.NO_SELECTION);
            }
            Class<?> weWorldClass = Class.forName("com.sk89q.worldedit.world.World", false, we.getClass().getClassLoader());
            Object region;
            try {
                region = session.getClass().getMethod("getSelection", weWorldClass).invoke(session, weWorld);
            } catch (java.lang.reflect.InvocationTargetException e) {
                // IncompleteRegionException: only one corner set
                return Area.problem(Problem.NO_SELECTION);
            }
            Object min = region.getClass().getMethod("getMinimumPoint").invoke(region);
            Object max = region.getClass().getMethod("getMaximumPoint").invoke(region);
            Method getX = min.getClass().getMethod("getX");
            Method getZ = min.getClass().getMethod("getZ");
            String worldName = (String) weWorld.getClass().getMethod("getName").invoke(weWorld);
            World world = player.getServer().getWorld(worldName);
            if (world == null) {
                return Area.problem(Problem.NO_SELECTION);
            }
            return new Area(world, (int) getX.invoke(min) >> 4, (int) getZ.invoke(min) >> 4,
                    (int) getX.invoke(max) >> 4, (int) getZ.invoke(max) >> 4, null);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("Could not read the WorldEdit selection: " + e, e);
        }
    }
}
