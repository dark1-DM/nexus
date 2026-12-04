package dev.nexus.world.region;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * An admin region. Changed only on the main thread through {@link RegionManager}, which re-indexes and saves it.
 * Flags a region doesn't set are inherited from its parent chain.
 */
public final class Region {

    public static final String GLOBAL = "__global__";

    private final String id;
    private final String world;
    private Shape shape;
    private int priority;
    private String parentId;
    private Region parent;
    private final Map<RegionFlag, Boolean> flags = new EnumMap<>(RegionFlag.class);
    private final Set<UUID> owners = new LinkedHashSet<>();
    private final Set<UUID> members = new LinkedHashSet<>();
    private String greeting;
    private String farewell;
    private final List<String> blockedCommands = new ArrayList<>();
    private long createdAt;
    private String createdBy;

    public Region(String id, String world, Shape shape) {
        this.id = normalizeId(id);
        this.world = world;
        this.shape = shape;
        this.createdAt = System.currentTimeMillis();
        this.createdBy = "";
    }

    /** Region ids are lower case; letters, digits, '-' and '_' (max 48). Returns null for an invalid id. */
    public static String validId(String id) {
        if (id == null) {
            return null;
        }
        String n = id.toLowerCase(Locale.ROOT);
        return n.matches("[a-z0-9_-]{1,48}") ? n : null;
    }

    static String normalizeId(String id) {
        return id.toLowerCase(Locale.ROOT);
    }

    public String id() {
        return id;
    }

    public String world() {
        return world;
    }

    public boolean isGlobal() {
        return shape instanceof Shape.Global;
    }

    public Shape shape() {
        return shape;
    }

    void shape(Shape shape) {
        this.shape = shape;
    }

    public int priority() {
        return priority;
    }

    void priority(int priority) {
        this.priority = priority;
    }

    public String parentId() {
        return parentId;
    }

    public Region parent() {
        return parent;
    }

    void parent(Region parent) {
        this.parent = parent;
        this.parentId = parent == null ? null : parent.id();
    }

    void parentId(String parentId) {
        this.parentId = parentId;
    }

    public Map<RegionFlag, Boolean> flags() {
        return Collections.unmodifiableMap(flags);
    }

    void flag(RegionFlag flag, Boolean value) {
        if (value == null) {
            flags.remove(flag);
        } else {
            flags.put(flag, value);
        }
    }

    /** The flag's value here or inherited from a parent; null when no region in the chain sets it. */
    public Boolean flagInherited(RegionFlag flag) {
        Region r = this;
        int depth = 0;
        while (r != null && depth++ < 16) {
            Boolean v = r.flags.get(flag);
            if (v != null) {
                return v;
            }
            r = r.parent;
        }
        return null;
    }

    public Set<UUID> owners() {
        return Collections.unmodifiableSet(owners);
    }

    public Set<UUID> members() {
        return Collections.unmodifiableSet(members);
    }

    Set<UUID> ownersMutable() {
        return owners;
    }

    Set<UUID> membersMutable() {
        return members;
    }

    /** Owner or member here or of a parent region. */
    public boolean isMember(UUID uuid) {
        Region r = this;
        int depth = 0;
        while (r != null && depth++ < 16) {
            if (r.owners.contains(uuid) || r.members.contains(uuid)) {
                return true;
            }
            r = r.parent;
        }
        return false;
    }

    public boolean isOwner(UUID uuid) {
        Region r = this;
        int depth = 0;
        while (r != null && depth++ < 16) {
            if (r.owners.contains(uuid)) {
                return true;
            }
            r = r.parent;
        }
        return false;
    }

    public String greeting() {
        return greeting;
    }

    void greeting(String greeting) {
        this.greeting = greeting == null || greeting.isBlank() ? null : greeting;
    }

    public String farewell() {
        return farewell;
    }

    void farewell(String farewell) {
        this.farewell = farewell == null || farewell.isBlank() ? null : farewell;
    }

    public List<String> blockedCommands() {
        return Collections.unmodifiableList(blockedCommands);
    }

    /** Blocked commands here and in the parent chain. */
    public Set<String> blockedCommandsInherited() {
        Set<String> out = new LinkedHashSet<>();
        Region r = this;
        int depth = 0;
        while (r != null && depth++ < 16) {
            out.addAll(r.blockedCommands);
            r = r.parent;
        }
        return out;
    }

    void blockedCommands(List<String> commands) {
        blockedCommands.clear();
        for (String c : commands) {
            String n = c.trim().toLowerCase(Locale.ROOT).replaceFirst("^/", "");
            if (!n.isEmpty() && !blockedCommands.contains(n)) {
                blockedCommands.add(n);
            }
        }
    }

    public long createdAt() {
        return createdAt;
    }

    void createdAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public String createdBy() {
        return createdBy;
    }

    void createdBy(String createdBy) {
        this.createdBy = createdBy == null ? "" : createdBy;
    }

    public boolean contains(int x, int y, int z) {
        return shape.contains(x, y, z);
    }

    @Override
    public String toString() {
        return "Region[" + world + "/" + id + "]";
    }
}
