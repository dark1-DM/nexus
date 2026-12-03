package dev.nexus.skills;

import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;

import java.util.List;

/**
 * One skill from skills.yml.
 *
 * @param xpFormula     XP needed to go from {@code level} to {@code level + 1}
 * @param sources       where XP comes from (value key {@code xp})
 * @param rewards       level rewards (exact levels and every-N)
 * @param auraSkill     AuraSkills skill id to read when AuraSkills owns skills ("" = none)
 */
public record Skill(String id, String name, Material icon, List<String> description, String permission,
                   int maxLevel, Formula xpFormula, List<ProgressSource> sources, List<Bonus> bonuses,
                   LevelRewards rewards, String auraSkill) {

    /** A passive bonus that grows with the level: {@code perLevel * level}, at most {@code max} (0 = no cap). */
    public record Bonus(BonusType type, double perLevel, double max, int everyLevels) {

        public double value(int level) {
            int steps = everyLevels > 1 ? level / everyLevels : level;
            double v = perLevel * steps;
            return max > 0 ? Math.min(max, v) : v;
        }
    }

    /** XP needed to go from this level to the next (at least 1). */
    public long xpFor(int level) {
        return Math.max(1, Math.round(xpFormula.eval("level", level)));
    }

    public Bonus bonus(BonusType type) {
        for (Bonus b : bonuses) {
            if (b.type() == type) {
                return b;
            }
        }
        return null;
    }
}
