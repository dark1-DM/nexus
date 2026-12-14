package dev.nexus.enchants;

import org.bukkit.Material;

import java.util.Locale;
import java.util.Set;

/** Item groups an enchantment can be limited to. Matching is by material name, so new tool tiers need no change. */
public final class Targets {

    private Targets() {
    }

    public static final Set<String> KNOWN = Set.of("ANY", "SWORD", "AXE", "PICKAXE", "SHOVEL", "HOE", "BOW", "CROSSBOW", "TRIDENT", "MACE",
            "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS", "ARMOR", "WEAPON", "TOOL");

    public static boolean matches(Set<String> targets, Material m) {
        if (targets.isEmpty()) {
            return true;
        }
        for (String t : targets) {
            if (matches(t, m)) {
                return true;
            }
        }
        return false;
    }

    public static boolean matches(String target, Material m) {
        String n = m.name();
        return switch (target.toUpperCase(Locale.ROOT)) {
            case "ANY" -> true;
            case "SWORD" -> n.endsWith("_SWORD");
            case "AXE" -> n.endsWith("_AXE");
            case "PICKAXE" -> n.endsWith("_PICKAXE");
            case "SHOVEL" -> n.endsWith("_SHOVEL");
            case "HOE" -> n.endsWith("_HOE");
            case "BOW" -> m == Material.BOW;
            case "CROSSBOW" -> m == Material.CROSSBOW;
            case "TRIDENT" -> m == Material.TRIDENT;
            case "MACE" -> m == Material.MACE;
            case "HELMET" -> n.endsWith("_HELMET") || m == Material.TURTLE_HELMET;
            case "CHESTPLATE" -> n.endsWith("_CHESTPLATE");
            case "LEGGINGS" -> n.endsWith("_LEGGINGS");
            case "BOOTS" -> n.endsWith("_BOOTS");
            case "ARMOR" -> matches("HELMET", m) || matches("CHESTPLATE", m) || matches("LEGGINGS", m) || matches("BOOTS", m);
            case "WEAPON" -> matches("SWORD", m) || matches("AXE", m) || matches("BOW", m) || matches("CROSSBOW", m)
                    || matches("TRIDENT", m) || matches("MACE", m);
            case "TOOL" -> matches("PICKAXE", m) || matches("AXE", m) || matches("SHOVEL", m) || matches("HOE", m);
            default -> false;
        };
    }
}
