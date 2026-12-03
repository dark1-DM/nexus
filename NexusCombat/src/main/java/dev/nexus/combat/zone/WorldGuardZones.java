package dev.nexus.combat.zone;

import org.bukkit.Location;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Set;

/**
 * WorldGuard 7 regions as safe zones, through reflection so NexusCombat runs without WorldGuard. A location is safe
 * when the PvP flag there is DENY ({@code pvp-deny-is-safe}) or it is inside one of the listed region ids. Method names
 * checked against worldguard-bukkit 7.0.21 / WorldEdit 7.4.6.
 */
public final class WorldGuardZones implements SafeZoneSource {

    private final Object container;
    private final Method createQuery;
    private final Method queryState;
    private final Method applicable;
    private final Method regions;
    private final Method regionId;
    private final Method adapt;
    private final Object pvpFlag;
    private final Object flagArray;
    private final Object deny;
    private final boolean pvpDenyIsSafe;
    private final Set<String> safeRegions;

    public WorldGuardZones(boolean pvpDenyIsSafe, Set<String> safeRegions) throws ReflectiveOperationException {
        Class<?> wg = Class.forName("com.sk89q.worldguard.WorldGuard");
        Object instance = wg.getMethod("getInstance").invoke(null);
        Object platform = wg.getMethod("getPlatform").invoke(instance);
        this.container = Class.forName("com.sk89q.worldguard.internal.platform.WorldGuardPlatform")
                .getMethod("getRegionContainer").invoke(platform);
        this.createQuery = container.getClass().getMethod("createQuery");
        Class<?> weLocation = Class.forName("com.sk89q.worldedit.util.Location");
        Class<?> associable = Class.forName("com.sk89q.worldguard.protection.association.RegionAssociable");
        Class<?> stateFlag = Class.forName("com.sk89q.worldguard.protection.flags.StateFlag");
        Class<?> query = Class.forName("com.sk89q.worldguard.protection.regions.RegionQuery");
        this.queryState = query.getMethod("queryState", weLocation, associable, stateFlag.arrayType());
        this.applicable = query.getMethod("getApplicableRegions", weLocation);
        this.regions = Class.forName("com.sk89q.worldguard.protection.ApplicableRegionSet").getMethod("getRegions");
        this.regionId = Class.forName("com.sk89q.worldguard.protection.regions.ProtectedRegion").getMethod("getId");
        this.adapt = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter").getMethod("adapt", Location.class);
        this.pvpFlag = Class.forName("com.sk89q.worldguard.protection.flags.Flags").getField("PVP").get(null);
        this.flagArray = java.lang.reflect.Array.newInstance(stateFlag, 1);
        java.lang.reflect.Array.set(flagArray, 0, pvpFlag);
        this.deny = Class.forName("com.sk89q.worldguard.protection.flags.StateFlag$State").getField("DENY").get(null);
        this.pvpDenyIsSafe = pvpDenyIsSafe;
        this.safeRegions = safeRegions;
    }

    @Override
    public String name() {
        return "WorldGuard";
    }

    @Override
    public String zoneAt(Location location) {
        try {
            Object where = adapt.invoke(null, location);
            Object query = createQuery.invoke(container);
            if (!safeRegions.isEmpty()) {
                Object set = applicable.invoke(query, where);
                for (Object r : (Iterable<?>) regions.invoke(set)) {
                    String id = (String) regionId.invoke(r);
                    if (safeRegions.contains(id.toLowerCase(Locale.ROOT))) {
                        return id;
                    }
                }
            }
            if (pvpDenyIsSafe && deny.equals(queryState.invoke(query, where, null, flagArray))) {
                Object set = applicable.invoke(query, where);
                for (Object r : (Iterable<?>) regions.invoke(set)) {
                    return (String) regionId.invoke(r);
                }
                return "__global__";
            }
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e.getCause() != null ? e.getCause() : e);
        }
    }
}
