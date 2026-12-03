package dev.nexus.core.reward;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * Rewards per level, shared by NexusSkills, NexusJobs and NexusOrigins:
 * <pre>
 * rewards:
 *   "10":    { money: 500, display: ["&lt;#FFB86B&gt;$500"] }      # reaching exactly level 10
 *   every-5: { items: [...], display: ["..."] }                  # levels 5, 10, 15...
 * </pre>
 * Each entry is a {@link RewardBundle}; {@code display} lines are what menus show for it.
 */
public final class LevelRewards {

    /** One reward with the lines menus show for it. */
    public record Entry(RewardBundle bundle, List<String> display) {
    }

    public static final LevelRewards NONE = new LevelRewards(new TreeMap<>(), Map.of());

    private final NavigableMap<Integer, Entry> exact;
    private final Map<Integer, Entry> every;

    private LevelRewards(NavigableMap<Integer, Entry> exact, Map<Integer, Entry> every) {
        this.exact = exact;
        this.every = every;
    }

    public static LevelRewards parse(ConfigurationSection section, Logger log, String where) {
        if (section == null) {
            return NONE;
        }
        TreeMap<Integer, Entry> exact = new TreeMap<>();
        Map<Integer, Entry> every = new HashMap<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(key);
            if (s == null) {
                continue;
            }
            boolean each = key.startsWith("every-");
            int n;
            try {
                n = Integer.parseInt(each ? key.substring(6) : key);
            } catch (NumberFormatException e) {
                log.warning(where + "." + key + ": use a level number or every-<n>; skipped.");
                continue;
            }
            if (n < 1) {
                log.warning(where + "." + key + ": levels start at 1; skipped.");
                continue;
            }
            Entry entry = new Entry(RewardBundle.parse(s, log), List.copyOf(s.getStringList("display")));
            if (each) {
                every.put(n, entry);
            } else {
                exact.put(n, entry);
            }
        }
        return new LevelRewards(exact, Map.copyOf(every));
    }

    /** Rewards for reaching this level: the exact one first, then every matching every-N. */
    public List<Entry> at(int level) {
        List<Entry> out = new ArrayList<>();
        Entry e = exact.get(level);
        if (e != null) {
            out.add(e);
        }
        every.forEach((n, r) -> {
            if (level % n == 0) {
                out.add(r);
            }
        });
        return out;
    }

    /** All display lines for a level (for menus). */
    public List<String> display(int level) {
        List<String> out = new ArrayList<>();
        at(level).forEach(e -> out.addAll(e.display()));
        return out;
    }

    public boolean isEmpty() {
        return exact.isEmpty() && every.isEmpty();
    }
}
