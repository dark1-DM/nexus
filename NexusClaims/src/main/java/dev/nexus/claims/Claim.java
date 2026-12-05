package dev.nexus.claims;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A claim: a named group of chunks in one world with an owner (null for server claims), trusted members and flags.
 * Changed on the main thread only, through {@link ClaimService}.
 */
public final class Claim {

    public record Member(UUID uuid, String name, TrustLevel level) {
    }

    private final String id;
    private UUID owner;
    private String ownerName;
    private String name;
    private final String world;
    private final long createdAt;
    private final Set<ChunkPos> chunks = new LinkedHashSet<>();
    private final Map<UUID, Member> members = new LinkedHashMap<>();
    private final EnumMap<ClaimFlag, Boolean> flags = new EnumMap<>(ClaimFlag.class);
    private final java.util.List<SubClaim> subclaims = new java.util.ArrayList<>();

    public Claim(String id, UUID owner, String ownerName, String name, String world, long createdAt) {
        this.id = id;
        this.owner = owner;
        this.ownerName = ownerName;
        this.name = name;
        this.world = world;
        this.createdAt = createdAt;
    }

    public String id() {
        return id;
    }

    public String shortId() {
        return id.substring(0, Math.min(8, id.length()));
    }

    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
    }

    void setOwner(UUID owner, String ownerName) {
        this.owner = owner;
        this.ownerName = ownerName;
    }

    public boolean isServerClaim() {
        return owner == null;
    }

    public boolean isOwnedBy(UUID uuid) {
        return owner != null && owner.equals(uuid);
    }

    public String name() {
        return name;
    }

    void setName(String name) {
        this.name = name;
    }

    public String world() {
        return world;
    }

    public long createdAt() {
        return createdAt;
    }

    public Set<ChunkPos> chunks() {
        return Collections.unmodifiableSet(chunks);
    }

    void addChunk(ChunkPos pos) {
        chunks.add(pos);
    }

    void removeChunk(ChunkPos pos) {
        chunks.remove(pos);
    }

    /** Sub-claims inside this claim (Stage 5), oldest first. */
    public java.util.List<SubClaim> subclaims() {
        return Collections.unmodifiableList(subclaims);
    }

    /** The smallest sub-claim containing the location, or null. */
    public SubClaim subclaimAt(org.bukkit.Location l) {
        SubClaim best = null;
        for (SubClaim s : subclaims) {
            if (s.contains(l) && (best == null || s.volume() < best.volume())) {
                best = s;
            }
        }
        return best;
    }

    public SubClaim subclaim(String nameOrId) {
        for (SubClaim s : subclaims) {
            if (s.name().equalsIgnoreCase(nameOrId) || s.id().startsWith(nameOrId.toLowerCase(java.util.Locale.ROOT))) {
                return s;
            }
        }
        return null;
    }

    void addSubclaim(SubClaim s) {
        subclaims.add(s);
    }

    void removeSubclaim(SubClaim s) {
        subclaims.remove(s);
    }

    public Map<UUID, Member> members() {
        return Collections.unmodifiableMap(members);
    }

    void putMember(Member m) {
        members.put(m.uuid(), m);
    }

    Member removeMember(UUID uuid) {
        return members.remove(uuid);
    }

    public TrustLevel levelOf(UUID uuid) {
        Member m = members.get(uuid);
        return m == null ? null : m.level();
    }

    public boolean flag(ClaimFlag flag) {
        return flags.getOrDefault(flag, false);
    }

    void setFlag(ClaimFlag flag, boolean value) {
        flags.put(flag, value);
    }

    public Map<ClaimFlag, Boolean> flags() {
        return Collections.unmodifiableMap(flags);
    }

    /** Flags as "pvp=false,explosions=true,..." for storage. */
    String flagsString() {
        StringBuilder sb = new StringBuilder();
        flags.forEach((f, v) -> sb.append(sb.isEmpty() ? "" : ",").append(f.id()).append('=').append(v));
        return sb.toString();
    }

    void parseFlags(String text, Map<ClaimFlag, Boolean> defaults) {
        flags.putAll(defaults);
        if (text == null || text.isBlank()) {
            return;
        }
        for (String part : text.split(",")) {
            String[] kv = part.split("=", 2);
            ClaimFlag f = ClaimFlag.parse(kv[0]);
            if (f != null && kv.length == 2) {
                flags.put(f, Boolean.parseBoolean(kv[1]));
            }
        }
    }

    /** Block centre of the first chunk, for display. */
    public String location() {
        ChunkPos first = chunks.isEmpty() ? new ChunkPos(world, 0, 0) : chunks.iterator().next();
        return first.centerX() + ", " + first.centerZ();
    }
}
