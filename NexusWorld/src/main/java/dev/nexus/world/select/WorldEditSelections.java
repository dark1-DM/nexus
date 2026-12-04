package dev.nexus.world.select;

import dev.nexus.world.region.Shape;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads a WorldEdit (or FastAsyncWorldEdit) selection through reflection, so NexusWorld runs without WorldEdit.
 * Polygonal (poly2d) selections become polygon regions; every other selection becomes its bounding box.
 */
public final class WorldEditSelections {

    /** A selection read from WorldEdit. */
    public record Read(String world, Shape shape) {
    }

    private WorldEditSelections() {
    }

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

    /** The player's selection, or null when WorldEdit is missing or nothing (complete) is selected. */
    public static Read of(Player player) {
        Plugin we = plugin(player.getServer());
        if (we == null) {
            return null;
        }
        try {
            Object session = we.getClass().getMethod("getSession", Player.class).invoke(we, player);
            Object weWorld = session.getClass().getMethod("getSelectionWorld").invoke(session);
            if (weWorld == null) {
                return null;
            }
            Class<?> weWorldClass = Class.forName("com.sk89q.worldedit.world.World", false, we.getClass().getClassLoader());
            Object region;
            try {
                region = session.getClass().getMethod("getSelection", weWorldClass).invoke(session, weWorld);
            } catch (java.lang.reflect.InvocationTargetException e) {
                return null; // IncompleteRegionException
            }
            String world = (String) weWorld.getClass().getMethod("getName").invoke(weWorld);
            Object min = region.getClass().getMethod("getMinimumPoint").invoke(region);
            Object max = region.getClass().getMethod("getMaximumPoint").invoke(region);
            int minY = coord(min, "y");
            int maxY = coord(max, "y");
            if (region.getClass().getSimpleName().equals("Polygonal2DRegion")) {
                List<int[]> points = new ArrayList<>();
                for (Object p : (List<?>) region.getClass().getMethod("getPoints").invoke(region)) {
                    points.add(new int[]{coord(p, "x"), coord(p, "z")});
                }
                if (points.size() >= 3) {
                    return new Read(world, Shape.Polygon.of(points, minY, maxY));
                }
            }
            return new Read(world, Shape.Cuboid.of(coord(min, "x"), minY, coord(min, "z"),
                    coord(max, "x"), maxY, coord(max, "z")));
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            throw new IllegalStateException("Could not read the WorldEdit selection: " + e, e);
        }
    }

    /** x/y/z of a WorldEdit vector: {@code x()} on WorldEdit 7.3+, {@code getX()}/{@code getBlockX()} before. */
    private static int coord(Object vector, String axis) throws ReflectiveOperationException {
        String upper = axis.toUpperCase(java.util.Locale.ROOT);
        for (String name : new String[]{axis, "get" + upper, "getBlock" + upper}) {
            try {
                Method m = vector.getClass().getMethod(name);
                Object v = m.invoke(vector);
                if (v instanceof Number n) {
                    return n.intValue();
                }
            } catch (NoSuchMethodException ignored) {
                // try the next name
            }
        }
        throw new NoSuchMethodException(vector.getClass().getName() + " has no " + axis);
    }
}
