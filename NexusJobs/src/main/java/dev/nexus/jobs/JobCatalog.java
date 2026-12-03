package dev.nexus.jobs;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Jobs read from jobs.yml. Invalid entries are skipped with a warning naming the path. */
public final class JobCatalog {

    public static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    /** Action type NexusJobs handles itself: entering a chunk few players have visited. */
    public static final String EXPLORE = "EXPLORE";
    public static final List<String> EXTRA_TYPES = List.of(EXPLORE);
    public static final List<String> VALUE_KEYS = List.of("money", "xp");
    static final Set<String> FORMULA_VARS = Set.of("level");

    private final Map<String, Job> jobs;

    private JobCatalog(Map<String, Job> jobs) {
        this.jobs = jobs;
    }

    public static JobCatalog load(ConfigFile file, ConfigFile config, Logger log) {
        Formula fallback = Formula.parseOr(config.getString("levels.xp-formula", "100 + 20 * (level - 1) ^ 1.4"),
                "100 + 20 * (level - 1) ^ 1.4", FORMULA_VARS, log, "config.yml levels.xp-formula");
        Formula salaryFallback = salary(config.getString("salary.formula", ""), null, log, "config.yml salary.formula");
        int defaultMax = Math.max(1, config.getInt("levels.max-level", 50));
        Map<String, Job> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("jobs");
        if (root == null) {
            log.warning("jobs.yml has no 'jobs' section; no jobs are loaded.");
            return new JobCatalog(out);
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            String where = "jobs.yml jobs." + id;
            if (s == null) {
                continue;
            }
            String key = id.toLowerCase(Locale.ROOT);
            if (!ID.matcher(key).matches()) {
                log.warning(where + ": job ids may only use a-z, 0-9, _ and - (max 32); skipped.");
                continue;
            }
            if (!s.getBoolean("enabled", true)) {
                continue;
            }
            Material icon = Material.matchMaterial(s.getString("icon", "BOOK"));
            if (icon == null || !icon.isItem()) {
                log.warning(where + ".icon: unknown item '" + s.getString("icon") + "', using BOOK.");
                icon = Material.BOOK;
            }
            Formula formula = s.isString("xp-formula")
                    ? Formula.parseOr(s.getString("xp-formula"), fallback.text(), FORMULA_VARS, log, where + ".xp-formula")
                    : fallback;
            List<ProgressSource> actions = ProgressSource.parseList(s.getMapList("actions"), VALUE_KEYS, EXTRA_TYPES, log,
                    where + ".actions");
            if (actions.isEmpty()) {
                log.warning(where + ": no valid actions, so this job pays nothing (it is still listed).");
            }
            List<Job.Perk> perks = new ArrayList<>();
            List<Map<?, ?>> rawPerks = s.getMapList("perks");
            for (int i = 0; i < rawPerks.size(); i++) {
                Job.Perk p = perk(rawPerks.get(i), log, where + ".perks[" + i + "]");
                if (p != null) {
                    perks.add(p);
                }
            }
            Formula salary = s.contains("salary") ? salary(s.getString("salary", ""), null, log, where + ".salary") : salaryFallback;
            out.put(key, new Job(key, s.getString("name", id), icon, s.getStringList("description"), s.getString("permission", ""),
                    Math.max(1, s.getInt("max-level", defaultMax)), formula, actions,
                    Math.max(0, s.getDouble("income-bonus-per-level", 0)), Math.max(0, s.getDouble("xp-bonus-per-level", 0)),
                    List.copyOf(perks), LevelRewards.parse(s.getConfigurationSection("rewards"), log, where + ".rewards"), salary));
        }
        return new JobCatalog(out);
    }

    /** Empty, "0", "none" or "off" = no salary. */
    private static Formula salary(String text, Formula fallback, Logger log, String where) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.equals("0") || t.equalsIgnoreCase("none") || t.equalsIgnoreCase("off")) {
            return fallback;
        }
        try {
            return Formula.parse(t, FORMULA_VARS);
        } catch (IllegalArgumentException e) {
            log.warning(where + ": " + e.getMessage() + "; no salary.");
            return fallback;
        }
    }

    private static Job.Perk perk(Map<?, ?> map, Logger log, String where) {
        String name = String.valueOf(map.get("effect")).toLowerCase(Locale.ROOT);
        PotionEffectType type = Registry.MOB_EFFECT.get(NamespacedKey.minecraft(name.replace(' ', '_')));
        if (type == null) {
            log.warning(where + ": unknown effect '" + map.get("effect") + "'; skipped.");
            return null;
        }
        int level = map.get("level") instanceof Number n ? n.intValue() : 1;
        int amp = map.get("amplifier") instanceof Number n2 ? n2.intValue() : 0;
        return new Job.Perk(Math.max(1, level), type, Math.max(0, Math.min(9, amp)));
    }

    public Collection<Job> all() {
        return jobs.values();
    }

    public Job get(String id) {
        return id == null ? null : jobs.get(id.toLowerCase(Locale.ROOT));
    }

    public List<String> ids() {
        return List.copyOf(jobs.keySet());
    }

    public int size() {
        return jobs.size();
    }
}
