package dev.nexus.items;

import dev.nexus.core.ability.AbilityAction;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One custom item from items.yml.
 *
 * @param version changes whenever the item's settings change; items made from an older version are refreshed
 */
public record CustomItem(String id, Material material, String name, List<String> lore, Rarity rarity, String category,
                         String itemModel, Integer customModelData, boolean glow, boolean unbreakable, Integer maxStack,
                         Integer maxDurability, Map<Enchantment, Integer> enchantments, List<ItemAttribute> attributes,
                         List<ItemAbility> abilities, List<HeldEffect> effects, Restrictions restrictions,
                         boolean vanillaCrafting, boolean canPlace, String version) {

    /** A vanilla attribute modifier the item carries. */
    public record ItemAttribute(Attribute attribute, double amount, AttributeModifier.Operation operation, EquipmentSlotGroup slot) {
    }

    /** When an ability runs. */
    public enum Trigger {
        RIGHT_CLICK, LEFT_CLICK, SNEAK_RIGHT_CLICK, SNEAK_LEFT_CLICK, HIT, KILL, BLOCK_BREAK, CONSUME
    }

    /** An active ability: what it does ({@link AbilityAction}), when, and how often. */
    public record ItemAbility(String id, String name, List<String> description, Trigger trigger, AbilityAction action,
                              int cooldownSeconds, double chance) {
    }

    /** Where the item must be for a passive effect: in the main hand, the off hand, either hand or worn as armour. */
    public enum Where {
        MAIN_HAND, OFF_HAND, HAND, WORN
    }

    /** A potion effect kept on the player while the item is held or worn. */
    public record HeldEffect(PotionEffectType effect, int amplifier, Where where) {
    }

    /**
     * Who may use the item's abilities, effects and melee damage. Empty values mean "anyone".
     *
     * @param origins NexusOrigins origin ids (read through the {@code origins_id} placeholder)
     */
    public record Restrictions(String permission, Set<String> worlds, int minLevel, Set<String> origins) {
        public static final Restrictions NONE = new Restrictions("", Set.of(), 0, Set.of());

        public boolean isEmpty() {
            return permission.isEmpty() && worlds.isEmpty() && minLevel <= 0 && origins.isEmpty();
        }
    }

    public ItemAbility ability(String abilityId) {
        for (ItemAbility a : abilities) {
            if (a.id().equalsIgnoreCase(abilityId)) {
                return a;
            }
        }
        return null;
    }
}
