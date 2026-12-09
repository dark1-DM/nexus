package dev.nexus.party;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A party: a short-lived group of players with one leader. Parties live in memory only. */
public final class Party {

    /** One member; {@code offlineSince} is 0 while the player is online. */
    public static final class Member {
        private final UUID id;
        private String name;
        private final long joinedAt;
        private long offlineSince;

        Member(UUID id, String name, long joinedAt) {
            this.id = id;
            this.name = name;
            this.joinedAt = joinedAt;
        }

        public UUID id() {
            return id;
        }

        public String name() {
            return name;
        }

        public long joinedAt() {
            return joinedAt;
        }

        public long offlineSince() {
            return offlineSince;
        }

        void name(String value) {
            this.name = value;
        }

        void offlineSince(long value) {
            this.offlineSince = value;
        }
    }

    private final UUID id = UUID.randomUUID();
    private String name;
    private UUID leader;
    private boolean open;
    private boolean friendlyFire;
    private final long createdAt = System.currentTimeMillis();
    private final Map<UUID, Member> members = new LinkedHashMap<>();

    Party(String name, UUID leader, String leaderName, boolean friendlyFire) {
        this.name = name;
        this.leader = leader;
        this.friendlyFire = friendlyFire;
        members.put(leader, new Member(leader, leaderName, createdAt));
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    void name(String value) {
        this.name = value;
    }

    public UUID leader() {
        return leader;
    }

    void leader(UUID value) {
        this.leader = value;
    }

    public boolean isLeader(UUID player) {
        return leader.equals(player);
    }

    public boolean open() {
        return open;
    }

    void open(boolean value) {
        this.open = value;
    }

    public boolean friendlyFire() {
        return friendlyFire;
    }

    void friendlyFire(boolean value) {
        this.friendlyFire = value;
    }

    public long createdAt() {
        return createdAt;
    }

    public int size() {
        return members.size();
    }

    public boolean has(UUID player) {
        return members.containsKey(player);
    }

    public Member member(UUID player) {
        return members.get(player);
    }

    /** Members in join order (the leader is not necessarily first after a promotion). */
    public List<Member> members() {
        return new ArrayList<>(members.values());
    }

    public String leaderName() {
        Member m = members.get(leader);
        return m == null ? "?" : m.name();
    }

    Member add(UUID player, String playerName) {
        Member m = new Member(player, playerName, System.currentTimeMillis());
        members.put(player, m);
        return m;
    }

    Member remove(UUID player) {
        return members.remove(player);
    }
}
