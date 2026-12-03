package dev.nexus.skills;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Skills read from skills.yml. Invalid entries are skipped with a warning naming the path. */
public final class SkillCatalog {

    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    static final Set<String> FORMULA_VARS = Set.of("level");

    private final Map<String, Skill> skills;

    private SkillCatalog(Map<String, Skill> skills) {
        this.skills = skills;
    }

    public static SkillCatalog load(ConfigFile file, ConfigFile config, Logger log) {
        String defaultFormula = config.getString("levels.xp-formula", "100 + 25 * (level - 1) ^ 1.5");
        Formula fallback = Formula.parseOr(defaultFormula, "100 + 25 * (level - 1) ^ 1.5", FORMULA_VARS, log,
                "config.yml levels.xp-formula");
        int defaultMax = Math.max(1, config.getInt("levels.max-level", 100));
        Map<String, Skill> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("skills");
        if (root == null) {
            log.warning("skills.yml has no 'skills' section; no skills are loaded.");
            return new SkillCatalog(out);
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            String where = "skills.yml skills." + id;
            if (s == null) {
                continue;
            }
            String key = id.toLowerCase(Locale.ROOT);
            if (!ID.matcher(key).matches()) {
                log.warning(where + ": skill ids may only use a-z, 0-9, _ and - (max 32); skipped.");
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
            List<ProgressSource> sources = ProgressSource.parseList(s.getMapList("sources"), List.of("xp"), List.of(), log,
                    where + ".sources");
            List<Skill.Bonus> bonuses = new ArrayList<>();
            ConfigurationSection b = s.getConfigurationSection("bonuses");
            if (b != null) {
                for (String bid : b.getKeys(false)) {
                    BonusType type = BonusType.byId(bid);
                    ConfigurationSection bs = b.getConfigurationSection(bid);
                    if (type == null || bs == null) {
                        log.warning(where + ".bonuses." + bid + ": unknown bonus (use double-drops, melee-damage,"
                                + " bow-damage, damage-reduction or max-health); skipped.");
                        continue;
                    }
                    bonuses.add(new Skill.Bonus(type, bs.getDouble("per-level", 0), Math.max(0, bs.getDouble("max", 0)),
                            Math.max(1, bs.getInt("every-levels", 1))));
                }
            }
            LevelRewards rewards = LevelRewards.parse(s.getConfigurationSection("rewards"), log, where + ".rewards");
            out.put(key, new Skill(key, s.getString("name", id), icon, s.getStringList("description"),
                    s.getString("permission", ""), Math.max(1, s.getInt("max-level", defaultMax)), formula,
                    sources, List.copyOf(bonuses), rewards,
                    s.getString("aura-skill", key)));
        }
        return new SkillCatalog(out);
    }

    public Collection<Skill> all() {
        return skills.values();
    }

    public Skill get(String id) {
        return id == null ? null : skills.get(id.toLowerCase(Locale.ROOT));
    }

    public List<String> ids() {
        return List.copyOf(skills.keySet());
    }

    public int size() {
        return skills.size();
    }
}
