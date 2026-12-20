package dev.nexus.enchants;

/** What an enchantment does. The numbers per level come from the {@code values} list of its definition. */
public enum EnchantEffect {
    /** Melee hit: heals the wearer by a fraction (value) of the damage dealt. */
    LIFESTEAL,
    /** Melee hit: poisons the target for {@code seconds}; value is the chance in percent. */
    VENOM,
    /** Armour: sends a fraction (value) of incoming melee damage back to the attacker. */
    REFLECT,
    /** Tool: smelts the drops of ores and sand that have a furnace recipe; value is the chance in percent. */
    SMELTER,
    /** Tool: broken blocks drop straight into the inventory. */
    MAGNET,
    /** Weapon or tool: extra experience from kills and ores, value is the bonus in percent. */
    SCHOLAR,
    /** Boots: speed effect while worn; value is the effect level (1 = Speed I). */
    SWIFT,
    /** Helmet: night vision while worn. */
    SIGHT;

    /** True when the effect is applied by a timer while the item is worn. */
    public boolean worn() {
        return this == SWIFT || this == SIGHT;
    }
}
