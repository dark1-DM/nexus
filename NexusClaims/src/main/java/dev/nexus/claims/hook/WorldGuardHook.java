package dev.nexus.claims.hook;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.ExternalProtection;
import org.bukkit.World;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Set;

/**
 * WorldGuard regions (WorldGuard 7), read through reflection so NexusClaims runs without WorldGuard. A chunk overlaps
 * when any region except {@code __global__} and the ids in {@code compatibility.worldguard.allowed-regions} touches it.
 */
public final class WorldGuardHook implements ExternalProtection {

    private final Object container;
    private final Method adaptWorld;
    private final Method getManager;
    private final Method blockVector;
    private final Constructor<?> cuboid;
    private final Method applicable;
    private final Method regionId;
    private final Set<String> allowed;

    public WorldGuardHook(Set<String> allowedRegions) throws ReflectiveOperationException {
        Class<?> wg = Class.forName("com.sk89q.worldguard.WorldGuard");
        Object instance = wg.getMethod("getInstance").invoke(null);
        Object platform = wg.getMethod("getPlatform").invoke(instance);
        Class<?> platformClass = Class.forName("com.sk89q.worldguard.internal.platform.WorldGuardPlatform");
        this.container = platformClass.getMethod("getRegionContainer").invoke(platform);
        Class<?> weWorld = Class.forName("com.sk89q.worldedit.world.World");
        this.adaptWorld = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter").getMethod("adapt", World.class);
        this.getManager = Class.forName("com.sk89q.worldguard.protection.regions.RegionContainer").getMethod("get", weWorld);
        Class<?> bv3 = Class.forName("com.sk89q.worldedit.math.BlockVector3");
        this.blockVector = bv3.getMethod("at", int.class, int.class, int.class);
        this.cuboid = Class.forName("com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion")
                .getConstructor(String.class, bv3, bv3);
        Class<?> region = Class.forName("com.sk89q.worldguard.protection.regions.ProtectedRegion");
        this.applicable = Class.forName("com.sk89q.worldguard.protection.managers.RegionManager")
                .getMethod("getApplicableRegions", region);
        this.regionId = region.getMethod("getId");
        this.allowed = allowedRegions;
    }

    @Override
    public String name() {
        return "WorldGuard";
    }

    @Override
    public String overlap(World world, ChunkPos chunk) {
        try {
            Object manager = getManager.invoke(container, adaptWorld.invoke(null, world));
            if (manager == null) {
                return null;
            }
            int x = chunk.x() << 4;
            int z = chunk.z() << 4;
            Object min = blockVector.invoke(null, x, world.getMinHeight(), z);
            Object max = blockVector.invoke(null, x + 15, world.getMaxHeight() - 1, z + 15);
            Object area = cuboid.newInstance("nexusclaims-check", min, max);
            for (Object r : (Iterable<?>) applicable.invoke(manager, area)) {
                String id = (String) regionId.invoke(r);
                if (!id.equals("__global__") && !allowed.contains(id.toLowerCase(Locale.ROOT))) {
                    return "region " + id;
                }
            }
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e.getCause() != null ? e.getCause() : e);
        }
    }
}
