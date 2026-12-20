package dev.nexus.forge;

import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlotGroup;

/** What kind of gear a stack is for the forge. Only weapons and armour take upgrades, gems and reforges. */
public enum ForgeCategory {
    WEAPON, ARMOR, TOOL;

    public static ForgeCategory of(Material m) {
        String n = m.name();
        if (n.endsWith("_SWORD") || n.endsWith("_AXE") || m == Material.TRIDENT || m == Material.MACE) {
            return WEAPON;
        }
        if (n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS")) {
            return ARMOR;
        }
        if (n.endsWith("_PICKAXE") || n.endsWith("_SHOVEL") || n.endsWith("_HOE")) {
            return TOOL;
        }
        return null;
    }

    public static EquipmentSlotGroup slotOf(Material m) {
        String n = m.name();
        if (n.endsWith("_HELMET")) {
            return EquipmentSlotGroup.HEAD;
        }
        if (n.endsWith("_CHESTPLATE")) {
            return EquipmentSlotGroup.CHEST;
        }
        if (n.endsWith("_LEGGINGS")) {
            return EquipmentSlotGroup.LEGS;
        }
        if (n.endsWith("_BOOTS")) {
            return EquipmentSlotGroup.FEET;
        }
        return EquipmentSlotGroup.MAINHAND;
    }
}
