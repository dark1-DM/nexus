package dev.nexus.dungeons;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One dungeon from dungeons.yml. */
public record DungeonDefinition(String id, String display, Material icon, String description, String instanceTemplate, int minParty, int maxParty,
                                int keys, Lockout lockout, int timeLimitMinutes, String entrance, String bossRoom, List<Weighted> pool,
                                int minRooms, int maxRooms, Map<String, RoomSettings> roomSettings, String boss, Material door, Material seal,
                                int doorHeight, Map<String, Difficulty> difficulties, String defaultDifficulty, Rewards rewards, int readySeconds,
                                int rejoinSeconds, int endSeconds) {

    public enum Objective { NONE, CLEAR, KEY, TIMER, SWITCHES }

    public enum LockoutType { NONE, DAILY, WEEKLY }

    public record Lockout(LockoutType type, int clears) {
        public static final Lockout NONE = new Lockout(LockoutType.NONE, 0);
    }

    public record Weighted(String template, int weight) {
    }

    public record MobSpawn(String mob, int count) {
    }

    /**
     * @param chestTable a loot table: a chest appears when the room is cleared and every player may open it once per run
     * @param seconds    TIMER: how long to hold out; SWITCHES: how long all switches may stay unfinished before they reset (0 = never)
     * @param waveSeconds TIMER: a new wave of the mobs every this many seconds
     */
    public record RoomSettings(Objective objective, List<MobSpawn> mobs, int seconds, int waveSeconds, int switches, String chestTable, String keeper) {
        public static final RoomSettings PLAIN = new RoomSettings(Objective.NONE, List.of(), 0, 0, 0, "", "");
    }

    public record Difficulty(String id, String display, double health, double damage, double mobs, int lives, int rooms) {
    }

    /** {@code table} is rolled for every member who finished; {@code group} hands one roll to the whole party through the table's own distribution. */
    public record Rewards(String table, boolean group) {
    }

    public RoomSettings settingsOf(String template) {
        return roomSettings.getOrDefault(template, RoomSettings.PLAIN);
    }

    public Difficulty difficulty(String id) {
        return difficulties.get(id == null ? defaultDifficulty : id.toLowerCase(Locale.ROOT));
    }

    public static DungeonDefinition from(String rawId, ConfigurationSection s, List<String> errors) {
        String id = rawId.toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,24}")) {
            errors.add(rawId + ": the id may only use letters, digits, - and _ (up to 24 characters)");
            return null;
        }
        String entrance = s.getString("entrance", "");
        String bossRoom = s.getString("boss-room", "");
        String boss = s.getString("boss", "");
        if (entrance.isBlank() || bossRoom.isBlank()) {
            errors.add(id + ": 'entrance' and 'boss-room' (Structures template ids) are required");
            return null;
        }
        List<Weighted> pool = new ArrayList<>();
        for (Map<?, ?> m : s.getMapList("rooms.pool")) {
            Object t = m.get("template");
            if (t != null) {
                Object w = m.get("weight");
                pool.add(new Weighted(String.valueOf(t), Math.max(1, w instanceof Number n ? n.intValue() : 1)));
            }
        }
        if (pool.isEmpty()) {
            errors.add(id + ": rooms.pool needs at least one template");
            return null;
        }
        int minRooms = Math.max(0, s.getInt("rooms.min", 2));
        int maxRooms = Math.max(minRooms, s.getInt("rooms.max", Math.max(minRooms, 4)));
        Map<String, RoomSettings> settings = new LinkedHashMap<>();
        ConfigurationSection rs = s.getConfigurationSection("room-settings");
        if (rs != null) {
            for (String template : rs.getKeys(false)) {
                ConfigurationSection r = rs.getConfigurationSection(template);
                if (r != null) {
                    settings.put(template, roomSettings(id, template, r, errors));
                }
            }
        }
        Map<String, Difficulty> difficulties = new LinkedHashMap<>();
        ConfigurationSection ds = s.getConfigurationSection("difficulties");
        if (ds != null) {
            for (String key : ds.getKeys(false)) {
                ConfigurationSection d = ds.getConfigurationSection(key);
                if (d != null) {
                    String did = key.toLowerCase(Locale.ROOT);
                    difficulties.put(did, new Difficulty(did, d.getString("display", key), Math.max(0.1, d.getDouble("health", 1)),
                            Math.max(0.1, d.getDouble("damage", 1)), Math.max(0.1, d.getDouble("mobs", 1)), Math.max(1, d.getInt("lives", 3)),
                            d.getInt("rooms", 0)));
                }
            }
        }
        if (difficulties.isEmpty()) {
            difficulties.put("normal", new Difficulty("normal", "Normal", 1, 1, 1, 3, 0));
        }
        String defaultDifficulty = difficulties.containsKey(s.getString("default-difficulty", "").toLowerCase(Locale.ROOT))
                ? s.getString("default-difficulty").toLowerCase(Locale.ROOT) : difficulties.keySet().iterator().next();
        LockoutType type = LockoutType.NONE;
        try {
            type = LockoutType.valueOf(s.getString("lockout.type", "none").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            errors.add(id + ": unknown lockout type '" + s.getString("lockout.type") + "', using none");
        }
        int minParty = Math.max(1, s.getInt("party.min", 1));
        return new DungeonDefinition(id, s.getString("display", id), material(s.getString("icon", "DEEPSLATE_BRICKS")), s.getString("description", ""),
                s.getString("instance", "dungeon"), minParty, Math.max(minParty, s.getInt("party.max", 5)), Math.max(0, s.getInt("keys", 0)),
                type == LockoutType.NONE ? Lockout.NONE : new Lockout(type, Math.max(1, s.getInt("lockout.clears", 1))),
                Math.max(0, s.getInt("time-limit-minutes", 30)), entrance, bossRoom, List.copyOf(pool), minRooms, maxRooms, Map.copyOf(settings), boss,
                block(s.getString("door", "IRON_BARS"), Material.IRON_BARS), block(s.getString("seal", "DEEPSLATE_BRICKS"), Material.DEEPSLATE_BRICKS),
                Math.max(1, Math.min(4, s.getInt("door-height", 2))), Map.copyOf(difficulties), defaultDifficulty,
                new Rewards(s.getString("rewards.table", ""), "group".equalsIgnoreCase(s.getString("rewards.mode", "personal"))),
                Math.max(5, s.getInt("ready-seconds", 60)), Math.max(0, s.getInt("rejoin-seconds", 120)), Math.max(0, s.getInt("end-seconds", 20)));
    }

    private static RoomSettings roomSettings(String dungeon, String template, ConfigurationSection r, List<String> errors) {
        Objective objective = Objective.NONE;
        try {
            objective = Objective.valueOf(r.getString("objective", "none").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            errors.add(dungeon + ": room " + template + " has the unknown objective '" + r.getString("objective") + "'");
        }
        List<MobSpawn> mobs = new ArrayList<>();
        for (Map<?, ?> m : r.getMapList("mobs")) {
            if (m.get("mob") != null) {
                Object c = m.get("count");
                mobs.add(new MobSpawn(String.valueOf(m.get("mob")), Math.max(1, c instanceof Number n ? n.intValue() : 1)));
            }
        }
        if ((objective == Objective.CLEAR || objective == Objective.KEY || objective == Objective.TIMER) && mobs.isEmpty()) {
            errors.add(dungeon + ": room " + template + " has the objective " + objective + " but lists no mobs, so it would open at once");
        }
        if (objective == Objective.KEY && r.getString("keeper", "").isBlank()) {
            errors.add(dungeon + ": room " + template + " has the objective KEY but names no keeper mob");
        }
        return new RoomSettings(objective, List.copyOf(mobs), Math.max(0, r.getInt("seconds", 0)), Math.max(0, r.getInt("wave-seconds", 0)),
                Math.max(1, r.getInt("switches", 3)), r.getString("chest.table", ""), r.getString("keeper", ""));
    }

    private static Material material(String name) {
        Material m = Material.matchMaterial(name);
        return m == null ? Material.DEEPSLATE_BRICKS : m;
    }

    private static Material block(String name, Material def) {
        Material m = Material.matchMaterial(name);
        return m != null && m.isBlock() ? m : def;
    }
}
