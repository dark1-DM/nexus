package dev.nexus.claims;

import org.bukkit.Location;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A box inside a claim with its own trusted players (Stage 5), e.g. a shop or a friend's house. Players trusted in the
 * sub-claim get that trust inside it. When {@code restricted}, the claim's own members (other than managers) have no
 * trust inside it, so only the owner, managers and the sub-claim's members can use it.
 * Changed on the main thread only, through {@link ClaimService}.
 */
public final class SubClaim {

    private final String id;
    private final String claimId;
    private String name;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;
    private boolean restricted;
    private final long createdAt;
    private final Map<UUID, Claim.Member> members = new LinkedHashMap<>();

    public SubClaim(String id, String claimId, String name, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                    boolean restricted, long createdAt) {
        this.id = id;
        this.claimId = claimId;
        this.name = name;
        this.minX = Math.min(minX, maxX);
        this.minY = Math.min(minY, maxY);
        this.minZ = Math.min(minZ, maxZ);
        this.maxX = Math.max(minX, maxX);
        this.maxY = Math.max(minY, maxY);
        this.maxZ = Math.max(minZ, maxZ);
        this.restricted = restricted;
        this.createdAt = createdAt;
    }

    public String id() {
        return id;
    }

    public String claimId() {
        return claimId;
    }

    public String name() {
        return name;
    }

    void setName(String name) {
        this.name = name;
    }

    public int minX() {
        return minX;
    }

    public int minY() {
        return minY;
    }

    public int minZ() {
        return minZ;
    }

    public int maxX() {
        return maxX;
    }

    public int maxY() {
        return maxY;
    }

    public int maxZ() {
        return maxZ;
    }

    public boolean restricted() {
        return restricted;
    }

    void setRestricted(boolean restricted) {
        this.restricted = restricted;
    }

    public long createdAt() {
        return createdAt;
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(Location l) {
        return contains(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    /** True when the two boxes share at least one block. */
    public boolean overlaps(SubClaim o) {
        return minX <= o.maxX && maxX >= o.minX && minY <= o.maxY && maxY >= o.minY && minZ <= o.maxZ && maxZ >= o.minZ;
    }

    public long volume() {
        return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }

    public Map<UUID, Claim.Member> members() {
        return Collections.unmodifiableMap(members);
    }

    void putMember(Claim.Member m) {
        members.put(m.uuid(), m);
    }

    Claim.Member removeMember(UUID uuid) {
        return members.remove(uuid);
    }

    public TrustLevel levelOf(UUID uuid) {
        Claim.Member m = members.get(uuid);
        return m == null ? null : m.level();
    }

    /** "x1,y1,z1 → x2,y2,z2" for display. */
    public String area() {
        return minX + "," + minY + "," + minZ + " → " + maxX + "," + maxY + "," + maxZ;
    }
}
