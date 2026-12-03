package dev.nexus.rewards;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Logger;

/** Everything defined in rewards.yml. */
public record RewardConfig(boolean calendarMode, ZoneId zone, boolean cycle, boolean resetOnMiss,
                           List<Entry> days, Map<Integer, Entry> milestones, List<Entry> playtime, List<Entry> rank,
                           List<Entry> weekly, List<Entry> monthly, java.time.DayOfWeek weekStart,
                           double streakBonusPercent, double streakBonusMax) {

    /**
     * One reward entry.
     *
     * @param amount day number, streak length, playtime minutes or cooldown seconds, depending on the list
     * @param repeat playtime rewards only: can be claimed again every {@code amount} minutes
     */
    public record Entry(String id, String name, Material icon, List<String> lore, int amount, boolean repeat,
                        String permission, RewardBundle rewards) {
    }

    public static RewardConfig load(ConfigFile file, Logger log) {
        ZoneId zone;
        String tz = file.getString("daily.timezone", "server");
        try {
            zone = tz.equalsIgnoreCase("server") ? ZoneId.systemDefault() : ZoneId.of(tz);
        } catch (DateTimeException e) {
            log.warning("Unknown daily.timezone '" + tz + "'; using the server's time zone.");
            zone = ZoneId.systemDefault();
        }
        List<Entry> days = new ArrayList<>();
        ConfigurationSection daySec = file.getSection("daily.days");
        if (daySec != null) {
            List<Integer> numbers = new ArrayList<>();
            for (String key : daySec.getKeys(false)) {
                try {
                    numbers.add(Integer.parseInt(key));
                } catch (NumberFormatException e) {
                    log.warning("daily.days." + key + " is not a day number; skipped.");
                }
            }
            numbers.sort(Integer::compare);
            int expected = 1;
            for (int n : numbers) {
                if (n != expected) {
                    log.warning("daily.days must be numbered 1, 2, 3...; stopping at day " + n + ".");
                    break;
                }
                days.add(entry(daySec.getConfigurationSection(String.valueOf(n)), String.valueOf(n), n, log));
                expected++;
            }
        }
        if (days.isEmpty()) {
            log.warning("rewards.yml defines no daily.days; daily rewards are off.");
        }
        Map<Integer, Entry> milestones = new TreeMap<>();
        ConfigurationSection ms = file.getSection("streak-milestones");
        if (ms != null) {
            for (String key : ms.getKeys(false)) {
                try {
                    int n = Integer.parseInt(key);
                    milestones.put(n, entry(ms.getConfigurationSection(key), "streak-" + n, n, log));
                } catch (NumberFormatException e) {
                    log.warning("streak-milestones." + key + " is not a number; skipped.");
                }
            }
        }
        List<Entry> playtime = list(file.getSection("playtime"), "minutes", log);
        List<Entry> rank = list(file.getSection("rank-rewards"), "cooldown-seconds", log);
        List<Entry> weekly = periodic(file.getSection("weekly"), log);
        List<Entry> monthly = periodic(file.getSection("monthly"), log);
        java.time.DayOfWeek weekStart;
        try {
            weekStart = java.time.DayOfWeek.valueOf(file.getString("week-starts", "MONDAY").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning("Unknown week-starts '" + file.getString("week-starts", "") + "'; weeks start on Monday.");
            weekStart = java.time.DayOfWeek.MONDAY;
        }
        return new RewardConfig(
                !file.getString("daily.reset", "calendar").toLowerCase(Locale.ROOT).equals("rolling"),
                zone,
                file.getBoolean("daily.cycle", true),
                file.getBoolean("daily.reset-streak-on-miss", true),
                List.copyOf(days), milestones, playtime, rank, weekly, monthly, weekStart,
                Math.max(0, file.getDouble("daily.streak-bonus.percent-per-day", 0)),
                Math.max(0, file.getDouble("daily.streak-bonus.max-percent", 0)));
    }

    private static List<Entry> list(ConfigurationSection root, String amountKey, Logger log) {
        List<Entry> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null) {
                continue;
            }
            int amount = s.getInt(amountKey, 0);
            if (amount <= 0) {
                log.warning(root.getCurrentPath() + "." + key + " needs " + amountKey + " above 0; skipped.");
                continue;
            }
            out.add(entry(s, key.toLowerCase(Locale.ROOT), amount, log));
        }
        return List.copyOf(out);
    }

    /** Weekly or monthly rewards: claimable once per calendar week or month. */
    private static List<Entry> periodic(ConfigurationSection root, Logger log) {
        List<Entry> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s != null) {
                out.add(entry(s, key.toLowerCase(Locale.ROOT), 1, log));
            }
        }
        return List.copyOf(out);
    }

    /** Bonus percent on the daily reward's money for a streak of {@code streak} days (0 = no bonus). */
    public double streakBonus(int streak) {
        if (streakBonusPercent <= 0 || streak <= 1) {
            return 0;
        }
        double bonus = (streak - 1) * streakBonusPercent;
        return streakBonusMax > 0 ? Math.min(streakBonusMax, bonus) : bonus;
    }

    private static Entry entry(ConfigurationSection s, String id, int amount, Logger log) {
        Material icon = ItemParser.parseMaterial(s.getString("icon", "CHEST"));
        return new Entry(id, s.getString("name", id), icon == null ? Material.CHEST : icon, s.getStringList("lore"),
                amount, s.getBoolean("repeat", false), s.getString("permission", ""),
                RewardBundle.parse(s.getConfigurationSection("rewards"), log));
    }

    public Entry playtimeEntry(String id) {
        return playtime.stream().filter(e -> e.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }

    public Entry rankEntry(String id) {
        return rank.stream().filter(e -> e.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }

    public List<Entry> entries(RewardKind kind) {
        return switch (kind) {
            case PLAYTIME -> playtime;
            case RANK -> rank;
            case WEEKLY -> weekly;
            case MONTHLY -> monthly;
        };
    }

    public Entry entry(RewardKind kind, String id) {
        return entries(kind).stream().filter(e -> e.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }
}
