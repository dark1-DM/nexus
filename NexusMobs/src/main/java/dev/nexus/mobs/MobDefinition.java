package dev.nexus.mobs;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One custom mob from mobs.yml. Fields that are null or 0 mean "leave the vanilla value". */
public record MobDefinition(String id, String display, EntityType type, Double health, Double damage, Double speed, Double armor,
                            Double followRange, Double knockbackResistance, Double scale, Map<EquipmentSlot, Material> equipment,
                            boolean glowing, boolean nameVisible, boolean silent, boolean baby,
                            String lootTable, int xp, boolean vanillaDrops, List<OnHit> onHit,
                            double aggroRange, boolean chase, int maxAlive, int despawnMinutes,
                            SpawnRule spawn) {

    public record OnHit(PotionEffectType effect, int seconds, int amplifier) {
    }

    /** Natural spawning around players. Attempts happen every natural.interval-seconds for each player. */
    public record SpawnRule(boolean enabled, Set<String> worlds, Set<String> biomes, String time, double chance, int minY, int maxY,
                            int maxLight, int maxNearby, int minDistance, int maxDistance) {
        public static final SpawnRule OFF = new SpawnRule(false, Set.of(), Set.of(), "any", 0, -64, 320, 15, 3, 16, 40);
    }

    /** Parses one entry. Problems are added to {@code errors}; returns null when the entry is unusable. */
    public static MobDefinition from(String id, ConfigurationSection s, List<String> errors) {
        String key = id.toLowerCase(Locale.ROOT);
        if (!key.matches("[a-z0-9_-]{1,32}")) {
            errors.add(id + ": the id may only use letters, digits, - and _");
            return null;
        }
        EntityType type;
        try {
            type = EntityType.valueOf(s.getString("type", "ZOMBIE").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            errors.add(key + ": unknown entity type '" + s.getString("type") + "'");
            return null;
        }
        if (type.getEntityClass() == null || !org.bukkit.entity.Mob.class.isAssignableFrom(type.getEntityClass())) {
            errors.add(key + ": " + type + " is not a mob that can be customised (needs an AI mob)");
            return null;
        }
        Map<EquipmentSlot, Material> equipment = new LinkedHashMap<>();
        ConfigurationSection eq = s.getConfigurationSection("equipment");
        if (eq != null) {
            for (String slot : eq.getKeys(false)) {
                try {
                    EquipmentSlot es = EquipmentSlot.valueOf(slot.toUpperCase(Locale.ROOT));
                    Material m = Material.matchMaterial(eq.getString(slot, ""));
                    if (m == null) {
                        errors.add(key + ": unknown material '" + eq.getString(slot) + "' for " + slot);
                    } else {
                        equipment.put(es, m);
                    }
                } catch (IllegalArgumentException e) {
                    errors.add(key + ": unknown equipment slot '" + slot + "'");
                }
            }
        }
        List<OnHit> hits = new ArrayList<>();
        for (String line : s.getStringList("on-hit")) { // "slowness:5:1" = effect:seconds:level
            String[] p = line.split(":");
            PotionEffectType t = p.length > 0 ? org.bukkit.Registry.POTION_EFFECT_TYPE.get(org.bukkit.NamespacedKey.minecraft(p[0].toLowerCase(Locale.ROOT))) : null;
            if (t == null) {
                errors.add(key + ": unknown potion effect in on-hit '" + line + "'");
                continue;
            }
            try {
                hits.add(new OnHit(t, p.length > 1 ? Integer.parseInt(p[1]) : 5, p.length > 2 ? Math.max(0, Integer.parseInt(p[2]) - 1) : 0));
            } catch (NumberFormatException e) {
                errors.add(key + ": bad number in on-hit '" + line + "'");
            }
        }
        SpawnRule rule = SpawnRule.OFF;
        ConfigurationSection sp = s.getConfigurationSection("spawn");
        if (sp != null) {
            rule = new SpawnRule(sp.getBoolean("enabled", true), lower(sp.getStringList("worlds")), lower(sp.getStringList("biomes")),
                    sp.getString("time", "any").toLowerCase(Locale.ROOT), Math.max(0, Math.min(1, sp.getDouble("chance", 0.05))),
                    sp.getInt("min-y", -64), sp.getInt("max-y", 320), sp.getInt("max-light", 15), Math.max(1, sp.getInt("max-nearby", 3)),
                    Math.max(4, sp.getInt("min-distance", 16)), Math.max(8, sp.getInt("max-distance", 40)));
        }
        return new MobDefinition(key, s.getString("display", id), type, opt(s, "health"), opt(s, "damage"), opt(s, "speed"), opt(s, "armor"),
                opt(s, "follow-range"), opt(s, "knockback-resistance"), opt(s, "scale"), equipment,
                s.getBoolean("glowing", false), s.getBoolean("name-visible", true), s.getBoolean("silent", false), s.getBoolean("baby", false),
                s.getString("loot-table", ""), Math.max(0, s.getInt("xp", 0)), s.getBoolean("vanilla-drops", false), hits,
                Math.max(0, s.getDouble("aggro-range", 0)), s.getBoolean("chase", false), Math.max(0, s.getInt("max-alive", 0)),
                Math.max(0, s.getInt("despawn-minutes", 0)), rule);
    }

    private static Double opt(ConfigurationSection s, String path) {
        return s.contains(path) ? s.getDouble(path) : null;
    }

    private static Set<String> lower(List<String> in) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String v : in) {
            out.add(v.toLowerCase(Locale.ROOT));
        }
        return out;
    }
}
