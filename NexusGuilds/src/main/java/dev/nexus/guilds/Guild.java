package dev.nexus.guilds;

import dev.nexus.core.util.StoredLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A guild and its members, as cached in memory. */
public final class Guild {

    /** One member of a guild. */
    public static final class Member {
        private final UUID id;
        private String name;
        private GuildRank rank;
        private final long joinedAt;
        private double contributed;

        Member(UUID id, String name, GuildRank rank, long joinedAt, double contributed) {
            this.id = id;
            this.name = name;
            this.rank = rank;
            this.joinedAt = joinedAt;
            this.contributed = contributed;
        }

        public UUID id() {
            return id;
        }

        public String name() {
            return name;
        }

        public GuildRank rank() {
            return rank;
        }

        public long joinedAt() {
            return joinedAt;
        }

        public double contributed() {
            return contributed;
        }

        void name(String value) {
            this.name = value;
        }

        void rank(GuildRank value) {
            this.rank = value;
        }

        void addContribution(double amount) {
            this.contributed += amount;
        }
    }

    private final UUID id;
    private String name;
    private String tag;
    private String description;
    private String motd;
    private int level;
    private double bank;
    private boolean open;
    private boolean friendlyFire;
    private StoredLocation home;
    private final long createdAt;
    private final Map<UUID, Member> members = new LinkedHashMap<>();

    Guild(UUID id, String name, String tag, String description, String motd, int level, double bank, boolean open,
          boolean friendlyFire, StoredLocation home, long createdAt) {
        this.id = id;
        this.name = name;
        this.tag = tag;
        this.description = description;
        this.motd = motd;
        this.level = level;
        this.bank = bank;
        this.open = open;
        this.friendlyFire = friendlyFire;
        this.home = home;
        this.createdAt = createdAt;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String key() {
        return key(name);
    }

    public static String key(String name) {
        return name.toLowerCase(java.util.Locale.ROOT);
    }

    public String tag() {
        return tag;
    }

    public String description() {
        return description;
    }

    public String motd() {
        return motd;
    }

    public int level() {
        return level;
    }

    public double bank() {
        return bank;
    }

    public boolean open() {
        return open;
    }

    public boolean friendlyFire() {
        return friendlyFire;
    }

    public StoredLocation home() {
        return home;
    }

    public long createdAt() {
        return createdAt;
    }

    void name(String v) {
        this.name = v;
    }

    void tag(String v) {
        this.tag = v;
    }

    void description(String v) {
        this.description = v;
    }

    void motd(String v) {
        this.motd = v;
    }

    void level(int v) {
        this.level = v;
    }

    void bank(double v) {
        this.bank = v;
    }

    void open(boolean v) {
        this.open = v;
    }

    void friendlyFire(boolean v) {
        this.friendlyFire = v;
    }

    void home(StoredLocation v) {
        this.home = v;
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

    /** Members, leader first, then by rank and join time. */
    public List<Member> members() {
        List<Member> list = new ArrayList<>(members.values());
        list.sort((a, b) -> a.rank() != b.rank() ? Integer.compare(b.rank().ordinal(), a.rank().ordinal())
                : Long.compare(a.joinedAt(), b.joinedAt()));
        return list;
    }

    public Member leader() {
        for (Member m : members.values()) {
            if (m.rank() == GuildRank.LEADER) {
                return m;
            }
        }
        return null;
    }

    public String leaderName() {
        Member l = leader();
        return l == null ? "?" : l.name();
    }

    void put(Member member) {
        members.put(member.id(), member);
    }

    Member remove(UUID player) {
        return members.remove(player);
    }
}
