package dev.nexus.magic;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Values from config.yml. */
public record MagicSettings(double baseMana, double regenPerSecond, double manaPerMasteryLevel, double maxManaCap, Map<String, Double> classBonus,
                            List<Integer> masteryThresholds, double powerPerMastery, double costReductionPerMastery, int loadoutSlots,
                            int particlesPerCast, int summonsPerPlayer, int summonsTotal, Set<EntityType> summonTypes, List<String> disabledWorlds,
                            Material wandMaterial, String wandName, boolean actionBar, double damageCap) {

    public static MagicSettings from(ConfigFile f) {
        Map<String, Double> classes = new HashMap<>();
        ConfigurationSection cs = f.getSection("mana.class-bonus");
        if (cs != null) {
            for (String k : cs.getKeys(false)) {
                classes.put(k.toLowerCase(Locale.ROOT), cs.getDouble(k));
            }
        }
        List<Integer> thresholds = new ArrayList<>();
        for (Object o : f.raw().getList("mastery.thresholds", List.of(0, 20, 60, 150, 400))) {
            if (o instanceof Number n) {
                thresholds.add(n.intValue());
            }
        }
        if (thresholds.isEmpty()) {
            thresholds.add(0);
        }
        Set<EntityType> summons = new LinkedHashSet<>();
        for (String s : f.getStringList("summon.allowed")) {
            try {
                summons.add(EntityType.valueOf(s.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                // unknown entity names are left out
            }
        }
        Material wand = Material.matchMaterial(f.getString("wand.material", "STICK"));
        return new MagicSettings(Math.max(0, f.getDouble("mana.base", 60)), Math.max(0, f.getDouble("mana.regen-per-second", 1.5)),
                Math.max(0, f.getDouble("mana.per-mastery-level", 2)), Math.max(1, f.getDouble("mana.max-cap", 400)), Map.copyOf(classes), List.copyOf(thresholds),
                Math.max(0, f.getDouble("mastery.power-per-level", 0.08)), Math.max(0, Math.min(0.1, f.getDouble("mastery.cost-reduction-per-level", 0.04))),
                Math.max(1, Math.min(6, f.getInt("loadout-slots", 4))), Math.max(0, f.getInt("caps.particles-per-cast", 40)), Math.max(1, f.getInt("summon.per-player", 3)),
                Math.max(1, f.getInt("summon.total", 60)), Set.copyOf(summons), f.getStringList("disabled-worlds"), wand == null ? Material.STICK : wand,
                f.getString("wand.name", "<#4F8CFF>Spell Wand"), f.getBoolean("action-bar", true), Math.max(0, f.getDouble("caps.spell-damage", 16)));
    }

    /** Mastery level (1 and up) for a number of casts. */
    public int masteryLevel(long casts) {
        int level = 1;
        for (int i = 0; i < masteryThresholds.size(); i++) {
            if (casts >= masteryThresholds.get(i)) {
                level = i + 1;
            }
        }
        return level;
    }
}
