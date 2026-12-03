package dev.nexus.origins;

import dev.nexus.core.progress.KeyFilter;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffectType;

import dev.nexus.core.ability.AbilityAction;
import dev.nexus.core.ability.AbilityType;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One origin from origins.yml: how it looks (name, icon, description, strengths and weaknesses shown in menus) and
 * what it does (attributes, conditional effects, passive rules, active abilities, levels and recipes).
 *
 * @param impact     a label for menus (e.g. low, medium, high)
 * @param sources    what gives origin XP (value key {@code xp})
 * @param recipes    ids of recipes in recipes.yml only members can craft
 */
public record Origin(String id, String name, Material icon, List<String> description, List<String> strengths,
                     List<String> weaknesses, String permission, String impact, List<AttributeMod> attributes,
                     List<ConditionalEffect> effects, List<Passive> passives, List<Ability> abilities, int maxLevel,
                     Formula xpFormula, List<ProgressSource> sources, LevelRewards rewards, List<String> recipes) {

    /**
     * An attribute change while in this origin, growing with the level: {@code amount + perLevel * (level - 1)}.
     * {@code operation} ADD_NUMBER adds, ADD_SCALAR adds a share (0.1 = +10 %).
     */
    public record AttributeMod(Attribute attribute, double amount, double perLevel, AttributeModifier.Operation operation) {

        public double at(int level) {
            return amount + perLevel * Math.max(0, level - 1);
        }
    }

    /** A potion effect members have while the condition holds (from a level on). */
    public record ConditionalEffect(PotionEffectType effect, int amplifier, Condition condition, int fromLevel) {
    }

    /** When something applies. */
    public enum Condition {
        ALWAYS, DAY, NIGHT, IN_WATER, ON_LAND, IN_RAIN, SUNLIGHT, UNDERGROUND, OVERWORLD, NETHER, END, SNEAKING, LOW_HEALTH
    }

    /** Kinds of passive rules. */
    public enum PassiveType {
        /** Damage the player deals is multiplied by {@code value} (targets: entity types; empty = all). */
        DAMAGE_DEALT,
        /** Damage the player takes from {@code causes} (empty = all) is multiplied by {@code value} (0 = immune). */
        DAMAGE_TAKEN,
        /** Heals {@code value} % of melee damage dealt. */
        LIFESTEAL,
        /** Sets the player on fire for {@code value} seconds each check while in direct sunlight without a helmet. */
        BURN_IN_SUNLIGHT,
        /** Deals {@code value} damage each check while in water or rain. */
        WATER_DAMAGE,
        /** Hunger is used {@code value} times as fast (0.5 = half). */
        HUNGER,
        /** These foods (targets) can't be eaten. */
        FORBIDDEN_FOOD,
        /** Vanilla experience orbs give {@code value} times as much. */
        EXPERIENCE
    }

    /** A passive rule. Fields a type doesn't use are ignored. */
    public record Passive(PassiveType type, double value, KeyFilter targets, Set<EntityDamageEvent.DamageCause> causes,
                          Condition condition, int fromLevel) {
    }

    /**
     * An active ability, used with the ability key (sneak + swap hands by default), /origin ability or the menu.
     *
     * @param params type settings (numbers as Double, {@code effects} as a list of maps)
     */
    public record Ability(String id, String name, List<String> description, AbilityAction action, int cooldownSeconds,
                          int unlockLevel) {

        public AbilityType type() {
            return action.type();
        }

        public double number(String key, double def) {
            return action.number(key, def);
        }
    }

    /** XP needed to go from this level to the next (at least 1). */
    public long xpFor(int level) {
        return Math.max(1, Math.round(xpFormula.eval("level", level)));
    }

    public Ability ability(String abilityId) {
        for (Ability a : abilities) {
            if (a.id().equalsIgnoreCase(abilityId)) {
                return a;
            }
        }
        return null;
    }
}
