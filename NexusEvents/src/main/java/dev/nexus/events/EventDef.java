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
                       boolean uniqueVictims, long target) {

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
            try {
                type = ProgressType.valueOf(s.getString("type", "MOB_KILL").toUpperCase(Locale.ROOT));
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
                    "community".equalsIgnoreCase(s.getString("mode", "competition")) ? Math.max(1, s.getLong("target", 1000)) : 0));
        }
        return out;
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
