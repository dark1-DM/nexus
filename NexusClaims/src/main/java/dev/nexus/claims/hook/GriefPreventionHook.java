package dev.nexus.claims.hook;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.ExternalProtection;
import org.bukkit.Location;
import org.bukkit.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;

/**
 * GriefPrevention claims (16.x), read through reflection so NexusClaims runs without GriefPrevention. Uses
 * GriefPrevention's own chunk index, so the check is cheap.
 */
public final class GriefPreventionHook implements ExternalProtection {

    private final Object plugin;
    private final Field dataStore;
    private final Method getClaims;
    private final Method lesser;
    private final Method greater;
    private final Method ownerName;

    public GriefPreventionHook() throws ReflectiveOperationException {
        Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
        this.plugin = gp.getField("instance").get(null);
        this.dataStore = gp.getField("dataStore");
        Class<?> store = Class.forName("me.ryanhamshire.GriefPrevention.DataStore");
        this.getClaims = store.getMethod("getClaims", int.class, int.class);
        Class<?> claim = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
        this.lesser = claim.getMethod("getLesserBoundaryCorner");
        this.greater = claim.getMethod("getGreaterBoundaryCorner");
        this.ownerName = claim.getMethod("getOwnerName");
    }

    @Override
    public String name() {
        return "GriefPrevention";
    }

    @Override
    public String overlap(World world, ChunkPos chunk) {
        try {
            Object store = dataStore.get(plugin);
            Collection<?> claims = (Collection<?>) getClaims.invoke(store, chunk.x(), chunk.z());
            int x0 = chunk.x() << 4;
            int z0 = chunk.z() << 4;
            for (Object c : claims) {
                Location lo = (Location) lesser.invoke(c);
                Location hi = (Location) greater.invoke(c);
                if (lo.getWorld() == null || !lo.getWorld().equals(world)) {
                    continue;
                }
                boolean overlaps = lo.getBlockX() <= x0 + 15 && hi.getBlockX() >= x0
                        && lo.getBlockZ() <= z0 + 15 && hi.getBlockZ() >= z0;
                if (overlaps) {
                    return "claim of " + ownerName.invoke(c);
                }
            }
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e.getCause() != null ? e.getCause() : e);
        }
    }
}
