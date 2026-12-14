package dev.nexus.classes;

import dev.nexus.core.ability.AbilityAction;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One class from classes.yml.
 *
 * @param weapons    weapon groups the class is trained in (SWORD, AXE, BOW, ...); others deal reduced damage
 * @param incompatible origin ids that cannot take this class
 */
public record ClassDef(String id, String name, Material icon, Role role, String description, double price, int maxLevel,
                       List<AttributeRule> attributes, double damageMultiplier, double healMultiplier, Set<String> weapons,
                       double offWeaponMultiplier, List<AbilityDef> abilities, int specLevel, Map<String, SpecDef> specs,
                       Set<String> incompatible) {

    /** An attribute the class gives: {@code base + perLevel * (level - 1)}. */
    public record AttributeRule(Attribute attribute, double base, double perLevel, AttributeModifier.Operation operation) {
        public double at(int level) {
            return base + perLevel * Math.max(0, level - 1);
        }
    }

    /** An active ability. {@code spec} is empty for abilities of the base class. */
    public record AbilityDef(String id, String name, String description, int unlockLevel, int cooldownSeconds, AbilityAction action, String spec) {
    }

    public record SpecDef(String id, String name, String description, List<AttributeRule> attributes) {
    }

    public AbilityDef ability(String abilityId) {
        for (AbilityDef a : abilities) {
            if (a.id().equals(abilityId)) {
                return a;
            }
        }
        return null;
    }

    /** True when the stack's type is one the class is trained in. */
    public boolean proficientWith(Material m) {
        if (weapons.isEmpty()) {
            return true;
        }
        String n = m.name();
        for (String w : weapons) {
            boolean match = switch (w) {
                case "SWORD" -> n.endsWith("_SWORD");
                case "AXE" -> n.endsWith("_AXE");
                case "PICKAXE" -> n.endsWith("_PICKAXE");
                case "BOW" -> m == Material.BOW;
                case "CROSSBOW" -> m == Material.CROSSBOW;
                case "TRIDENT" -> m == Material.TRIDENT;
                case "MACE" -> m == Material.MACE;
                case "FIST" -> m.isAir();
                default -> false;
            };
            if (match) {
                return true;
            }
        }
        return false;
    }
}
