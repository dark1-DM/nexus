package dev.nexus.classes;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Values from config.yml. */
public record ClassSettings(int loadoutSlots, int swapLockSeconds, int switchCooldownHours, boolean blockSwitchInCombat, double specChangeCost,
                            double xpBase, double xpGrowth, Map<String, Double> xpSources, Map<Role, Map<String, Double>> roleBonus,
                            double damageMultiplierCap, double healCap, double damageCap, double powerPerLevel, Map<Attribute, Double> attributeCaps,
                            List<String> disabledWorlds, Material wandMaterial, String wandName) {

    public static ClassSettings from(ConfigFile f) {
        Map<String, Double> sources = new HashMap<>();
        ConfigurationSection xs = f.getSection("xp.sources");
        if (xs != null) {
            for (String k : xs.getKeys(false)) {
                sources.put(k.toUpperCase(Locale.ROOT), xs.getDouble(k));
            }
        }
        Map<Role, Map<String, Double>> bonus = new HashMap<>();
        for (Role r : Role.values()) {
            Map<String, Double> m = new HashMap<>();
            ConfigurationSection bs = f.getSection("xp.role-bonus." + r.name().toLowerCase(Locale.ROOT));
            if (bs != null) {
                for (String k : bs.getKeys(false)) {
                    m.put(k.toUpperCase(Locale.ROOT), bs.getDouble(k));
                }
            }
            bonus.put(r, Map.copyOf(m));
        }
        Map<Attribute, Double> caps = new HashMap<>();
        ConfigurationSection cs = f.getSection("caps.attributes");
        if (cs != null) {
            for (String k : cs.getKeys(false)) {
                Attribute a = ClassCatalog.attribute(k);
                if (a != null) {
                    caps.put(a, cs.getDouble(k));
                }
            }
        }
        Material wand = Material.matchMaterial(f.getString("wand.material", "BLAZE_ROD"));
        return new ClassSettings(Math.max(1, Math.min(5, f.getInt("loadout-slots", 3))), Math.max(0, f.getInt("swap-lock-seconds", 20)),
                Math.max(0, f.getInt("switch-cooldown-hours", 24)), f.getBoolean("block-switch-in-combat", true), Math.max(0, f.getDouble("spec-change-cost", 500)),
                Math.max(1, f.getDouble("xp.base", 100)), Math.max(1, f.getDouble("xp.growth", 1.15)), Map.copyOf(sources), Map.copyOf(bonus),
                Math.max(1, f.getDouble("caps.damage-multiplier", 1.5)), Math.max(0, f.getDouble("caps.heal", 12)), Math.max(0, f.getDouble("caps.ability-damage", 14)),
                Math.max(0, f.getDouble("ability-power-per-level", 0.02)), Map.copyOf(caps), f.getStringList("disabled-worlds"),
                wand == null ? Material.BLAZE_ROD : wand, f.getString("wand.name", "<#9d8cff>Ability Focus"));
    }

    /** XP needed to go from {@code level} to the next one. */
    public double xpFor(int level) {
        return Math.round(xpBase * Math.pow(xpGrowth, Math.max(0, level - 1)));
    }
}
