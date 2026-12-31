package dev.nexus.events;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.ProgressType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** One competition from config.yml. Prizes: position (1 based) to money in cents and console commands. */
public record EventDef(String id, String name, Material icon, ProgressType type, Set<String> keys, int durationMinutes, int everyMinutes, List<LocalTime> dailyAt,
                       long minScore, int maxScorePerMinute, List<Prize> prizes, Set<DayOfWeek> days, Prize participation,
                       boolean uniqueVictims, long target, Arena arena) {

    public enum Kind {
        SUPPLY_DROP, TREASURE_HUNT, KING_OF_THE_HILL, BOSS_INVASION;

        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /** Where and how a world event happens; null for competitions and community goals. */
    public record Arena(Kind kind, String world, int minRadius, int maxRadius, int count, int spread, int zone, String boss, Material block) {
    }

    /** A community goal: the whole server collects {@code target}, and nothing is paid if it is missed. */
    public boolean community() {
        return target > 0;
    }

    public record Prize(int position, long moneyCents, List<String> commands) {
    }

    public static List<EventDef> load(ConfigFile f) {
        List<EventDef> out = new ArrayList<>();
        ConfigurationSection sec = f.getSection("events");
        if (sec == null) {
            return out;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection s = sec.getConfigurationSection(id);
            if (s == null || !s.getBoolean("enabled", true)) {
                continue;
            }
            ProgressType type;
            Arena arena = null;
            try {
                if ("world".equalsIgnoreCase(s.getString("mode", ""))) {
                    type = ProgressType.CUSTOM; // world events score by themselves, not from progress
                    arena = arena(s);
                } else {
                    type = ProgressType.valueOf(s.getString("type", "MOB_KILL").toUpperCase(Locale.ROOT));
                }
            } catch (IllegalArgumentException e) {
                continue;
            }
            Set<String> keys = new java.util.HashSet<>();
            for (String k : s.getStringList("keys")) {
                keys.add(k.toUpperCase(Locale.ROOT));
            }
            List<LocalTime> times = new ArrayList<>();
            for (String t : s.getStringList("daily-at")) {
                try {
                    times.add(LocalTime.parse(t));
                } catch (RuntimeException ignored) {
                }
            }
            List<Prize> prizes = new ArrayList<>();
            ConfigurationSection ps = s.getConfigurationSection("prizes");
            if (ps != null) {
                for (String pos : ps.getKeys(false)) {
                    try {
                        ConfigurationSection p = ps.getConfigurationSection(pos);
                        prizes.add(new Prize(Integer.parseInt(pos), Math.max(0, Math.round(p.getDouble("money", 0) * 100)), p.getStringList("commands")));
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            prizes.sort(java.util.Comparator.comparingInt(Prize::position));
            Set<DayOfWeek> days = new java.util.HashSet<>();
            for (String day : s.getStringList("days")) {
                DayOfWeek parsed = day(day);
                if (parsed != null) {
                    days.add(parsed);
                }
            }
            Prize participation = null;
            ConfigurationSection part = s.getConfigurationSection("participation");
            if (part != null) {
                long cents = Math.max(0, Math.round(part.getDouble("money", 0) * 100));
                List<String> commands = part.getStringList("commands");
                if (cents > 0 || !commands.isEmpty()) {
                    participation = new Prize(0, cents, commands);
                }
            }
            Material icon = Material.matchMaterial(s.getString("icon", "GOLDEN_SWORD"));
            out.add(new EventDef(id.toLowerCase(Locale.ROOT), s.getString("name", id), icon == null ? Material.GOLDEN_SWORD : icon, type, Set.copyOf(keys),
                    Math.max(1, s.getInt("duration-minutes", 30)), Math.max(0, s.getInt("every-minutes", 0)), List.copyOf(times), Math.max(1, s.getLong("min-score", 1)),
                    Math.max(1, s.getInt("max-score-per-minute", 600)), List.copyOf(prizes), Set.copyOf(days), participation,
                    s.getBoolean("unique-victims", true),
                    "community".equalsIgnoreCase(s.getString("mode", "competition")) ? Math.max(1, s.getLong("target", 1000)) : 0, arena));
        }
        return out;
    }

    private static Arena arena(ConfigurationSection s) {
        Kind kind = Kind.valueOf(s.getString("kind", "supply-drop").toUpperCase(Locale.ROOT).replace('-', '_'));
        int min = Math.max(0, s.getInt("min-radius", 200));
        Material block = Material.matchMaterial(s.getString("block", "RAW_GOLD_BLOCK"));
        return new Arena(kind, s.getString("world", "world"), min, Math.max(min, s.getInt("max-radius", 1000)), Math.max(1, s.getInt("count", 5)),
                Math.max(4, s.getInt("spread", 40)), Math.max(2, s.getInt("zone-radius", 5)), s.getString("boss", ""),
                block == null || !block.isBlock() || block.isAir() ? Material.RAW_GOLD_BLOCK : block);
    }

    /** {@code monday} or {@code mon}; null when it is neither. */
    public static DayOfWeek day(String text) {
        String t = text == null ? "" : text.trim().toUpperCase(Locale.ROOT);
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.name().equals(t) || (t.length() == 3 && d.name().startsWith(t))) {
                return d;
            }
        }
        return null;
    }
}
