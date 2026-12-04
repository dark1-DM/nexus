package dev.nexus.world.region;

import java.util.List;
import java.util.UUID;

/** Builds detached regions (importers, tests) before they are handed to {@link RegionManager#putAll}. */
public final class RegionBuilder {

    private RegionBuilder() {
    }

    public static Region create(String id, String world, Shape shape, int priority, String createdBy) {
        Region r = new Region(id, world, shape);
        r.priority(priority);
        r.createdBy(createdBy);
        return r;
    }

    public static void flag(Region r, RegionFlag flag, Boolean value) {
        r.flag(flag, value);
    }

    public static void people(Region r, List<UUID> uuids, boolean owners) {
        (owners ? r.ownersMutable() : r.membersMutable()).addAll(uuids);
    }

    public static void parentId(Region r, String parent) {
        r.parentId(parent);
    }

    public static void greeting(Region r, String text) {
        r.greeting(text);
    }

    public static void farewell(Region r, String text) {
        r.farewell(text);
    }

    public static void blocked(Region r, List<String> commands) {
        r.blockedCommands(commands);
    }
}
