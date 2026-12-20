package dev.nexus.mounts;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

public record MountSettings(int garageBase, int maxLevel, double upgradeCost, int activeCap, boolean dismountInCombat, int downedSeconds, int staminaMax,
                            int staminaRegenPerSecond, int dashCost, double dashPower, Set<String> disabledWorlds, int nameMin, int nameMax,
                            boolean lockHorses, boolean resummonOnJoin) {

    public static MountSettings from(ConfigFile c) {
        return new MountSettings(Math.max(1, c.getInt("garage.base", 3)), Math.max(1, c.getInt("upgrades.max-level", 5)), Math.max(0, c.getDouble("upgrades.cost", 400)),
                Math.max(1, c.getInt("limits.active-total", 200)), c.getBoolean("combat.dismount", true), Math.max(10, c.getInt("downed.seconds", 60)),
                Math.max(10, c.getInt("stamina.max", 100)), Math.max(1, c.getInt("stamina.regen-per-second", 8)), Math.max(1, c.getInt("stamina.dash-cost", 35)),
                Math.max(0.2, c.getDouble("stamina.dash-power", 1.1)), new HashSet<>(c.getStringList("disabled-worlds")), Math.max(1, c.getInt("names.min", 2)),
                Math.max(4, c.getInt("names.max", 16)), c.getBoolean("locks.enabled", true), c.getBoolean("summon.resummon-on-join", false));
    }

    public static Map<String, MountKind> kinds(ConfigurationSection root, Logger log) {
        Map<String, MountKind> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping mount " + id + ": the id may only have lower-case letters, digits and _.");
                continue;
            }
            EntityType type;
            try {
                type = EntityType.valueOf(s.getString("entity", "HORSE").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                log.warning("Skipping mount " + id + ": unknown entity " + s.getString("entity"));
                continue;
            }
            if (type.getEntityClass() == null || !org.bukkit.entity.AbstractHorse.class.isAssignableFrom(type.getEntityClass())) {
                log.warning("Skipping mount " + id + ": " + type + " cannot be ridden like a horse.");
                continue;
            }
            Material icon = Material.matchMaterial(s.getString("icon", "SADDLE"));
            out.put(id, new MountKind(id, s.getString("name", id), type, icon == null ? Material.SADDLE : icon, s.getString("description", ""), s.getDouble("speed", 0.225),
                    s.getDouble("jump", 0.7), s.getDouble("health", 20), s.getDouble("speed-per-level", 0.02), s.getDouble("jump-per-level", 0.05),
                    s.getDouble("health-per-level", 2), s.getString("variant", "")));
        }
        return out;
    }
}
