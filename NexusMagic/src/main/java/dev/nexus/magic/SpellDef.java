package dev.nexus.magic;

import dev.nexus.core.ability.AbilityAction;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.EntityType;

import java.util.List;
import java.util.Map;

/**
 * One spell from spells.yml.
 *
 * @param action   what AREA, BUFF and UTILITY spells run (null for PROJECTILE and SUMMON)
 * @param recipe   how to craft the spellbook, or null when it cannot be crafted
 */
public record SpellDef(String id, String name, String school, SpellType type, Material icon, int mana, int cooldownSeconds, String description,
                       double damage, double range, int fireTicks, Particle particle, AbilityAction action, EntityType summon, int summonCount,
                       int summonSeconds, Recipe recipe) {

    /** A spellbook recipe: components from the inventory, money, and the spells that must be known before it shows up. */
    public record Recipe(Map<Material, Integer> components, double cost, List<String> requires) {
    }
}
