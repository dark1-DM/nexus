package dev.nexus.enchants;

import org.bukkit.Material;

import java.util.List;
import java.util.Set;

/**
 * One custom enchantment from enchants.yml.
 *
 * @param values   one number per level (the last one repeats when the list is shorter than the maximum level)
 * @param targets  group names such as SWORD or ARMOR, see {@link Targets}
 * @param weight   how often the enchanting table picks it among the ones that fit
 */
public record EnchantDef(String id, String name, int maxLevel, String rarity, EnchantEffect effect, List<Double> values,
                         int seconds, Set<String> targets, Set<String> conflicts, int weight, String description) {

    public double value(int level) {
        if (values.isEmpty()) {
            return 0;
        }
        return values.get(Math.max(0, Math.min(values.size() - 1, level - 1)));
    }

    public boolean worn() {
        return effect.worn();
    }

    public boolean fits(Material material) {
        return Targets.matches(targets, material);
    }
}
