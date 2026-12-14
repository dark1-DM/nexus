package dev.nexus.pets;

import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import java.util.List;
import java.util.Map;

/** One kind of pet as written in pets.yml. */
public record PetSpecies(String id, String name, EntityType entity, String rarity, Material icon, String description, boolean baby, List<Material> foods,
                         double health, double healthPerLevel, double damage, double damagePerLevel, double speed, List<Passive> passives,
                         Ability ability, Evolution evolution, Map<String, String> skins, String defaultSkin) {

    /** A buff the owner gets while the pet is out and happy. Either a potion effect or an attribute change that grows with the level. */
    public record Passive(String type, String effect, String attribute, double amount, double perLevel, int amplifier, int minLevel, String text) {
    }

    /** The one active ability: heal, strike, shield or boost. */
    public record Ability(String id, String name, String type, double amount, double perLevel, int cooldownSeconds, int minLevel, String description,
                          List<String> effects) {
    }

    public record Evolution(int level, String into, double cost) {
    }

    public double healthAt(int level) {
        return health + healthPerLevel * (level - 1);
    }

    public double damageAt(int level) {
        return damage + damagePerLevel * (level - 1);
    }
}
