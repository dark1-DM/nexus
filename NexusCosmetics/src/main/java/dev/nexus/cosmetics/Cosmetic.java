package dev.nexus.cosmetics;

import org.bukkit.Material;

import java.util.List;

/**
 * One cosmetic from cosmetics.yml.
 *
 * @param permission the permission that unlocks it (always set; defaults to nexuscosmetics.cosmetic.&lt;id&gt;)
 * @param effect     the effect of every type except pets (null for pets)
 * @param pet        the pet of pet cosmetics (null otherwise)
 */
public record Cosmetic(String id, CosmeticType type, String name, Material icon, List<String> description, String rarity,
                       Unlock unlock, double price, String permission, EffectSpec effect, PetSpec pet) {

    /** How a cosmetic is unlocked. Players with its permission always own it. */
    public enum Unlock {
        /** Only through the permission (ranks, events, /cosmetics give). */
        PERMISSION,
        /** Everyone owns it. */
        FREE,
        /** Bought in the menu for the price. */
        PURCHASE
    }

    public boolean buyable() {
        return unlock == Unlock.PURCHASE && price > 0;
    }
}
