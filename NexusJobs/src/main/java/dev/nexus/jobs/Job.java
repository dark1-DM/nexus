package dev.nexus.jobs;

import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;
import org.bukkit.potion.PotionEffectType;

import java.util.List;

/**
 * One job from jobs.yml.
 *
 * @param actions           paying actions (value keys {@code money} and {@code xp})
 * @param xpFormula         job XP needed to go from {@code level} to {@code level + 1}
 * @param incomeBonus       extra money per level in percent (1.0 = +1 % per level)
 * @param xpBonus           extra job XP per level in percent
 * @param perks             potion effects members get from a level on
 * @param salary            money paid every salary interval to active members (variable {@code level}); null = none
 */
public record Job(String id, String name, Material icon, List<String> description, String permission, int maxLevel,
                  Formula xpFormula, List<ProgressSource> actions, double incomeBonus, double xpBonus, List<Perk> perks,
                  LevelRewards rewards, Formula salary) {

    /** A potion effect members get while they are at least {@code level}. */
    public record Perk(int level, PotionEffectType effect, int amplifier) {
    }

    /** XP needed to go from this level to the next (at least 1). */
    public long xpFor(int level) {
        return Math.max(1, Math.round(xpFormula.eval("level", level)));
    }

    /** Money multiplier at a level: {@code 1 + incomeBonus * (level - 1) / 100}. */
    public double incomeMultiplier(int level) {
        return 1 + incomeBonus * Math.max(0, level - 1) / 100.0;
    }

    public double xpMultiplier(int level) {
        return 1 + xpBonus * Math.max(0, level - 1) / 100.0;
    }

    public double salaryAt(int level) {
        return salary == null ? 0 : Math.max(0, salary.eval("level", level));
    }
}
