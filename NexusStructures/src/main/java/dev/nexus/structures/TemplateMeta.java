package dev.nexus.structures;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The settings next to a template file ({@code <id>.yml}): where it may appear, what it holds and how it is protected. */
public record TemplateMeta(String name, String description, String category, Material icon, boolean skipAir, int groundOffset,
                           Natural natural, Map<String, Boolean> protect, String greeting, String farewell, int regenMinutes,
                           List<LootPoint> loot, List<MobPoint> mobs, List<PoiDef> pois, List<Connector> connectors) {

    public record Natural(boolean enabled, double chance, int weight, List<String> biomes, List<String> worlds,
                          int minSpawnDistance, int maxSpawnDistance, int spacing, int maxSlope) {
    }

    public record LootPoint(int x, int y, int z, String table) {
    }

    public record MobPoint(int x, int y, int z, String mob) {
    }

    public record PoiDef(String id, String name, int x, int y, int z, int radius, boolean hidden) {
    }

    /** A door or opening other templates can attach to; {@code facing} is a compass name (north, east, south, west). */
    public record Connector(int x, int y, int z, String facing) {
    }

    public static TemplateMeta defaults(String id) {
        return new TemplateMeta(id, "", "misc", Material.STRUCTURE_BLOCK, true, 0,
                new Natural(false, 0, 1, List.of(), List.of(), 0, 0, 0, 6), Map.of(), "", "", 0,
                List.of(), List.of(), List.of(), List.of());
    }

    public static TemplateMeta parse(String id, ConfigurationSection s) {
        if (s == null) {
            return defaults(id);
        }
        ConfigurationSection n = s.getConfigurationSection("natural");
        Natural natural = n == null ? defaults(id).natural() : new Natural(n.getBoolean("enabled", false),
                Math.max(0, Math.min(1, n.getDouble("chance", 0.005))), Math.max(1, n.getInt("weight", 1)),
                lower(n.getStringList("biomes")), n.getStringList("worlds"), Math.max(0, n.getInt("min-spawn-distance", 0)),
                Math.max(0, n.getInt("max-spawn-distance", 0)), Math.max(0, n.getInt("spacing", 300)), Math.max(0, n.getInt("max-slope", 6)));
        Map<String, Boolean> protect = new LinkedHashMap<>();
        ConfigurationSection p = s.getConfigurationSection("protect");
        if (p != null) {
            for (String key : p.getKeys(false)) {
                if (p.isBoolean(key)) {
                    protect.put(key.toLowerCase(Locale.ROOT), p.getBoolean(key));
                }
            }
        }
        Material icon = Material.matchMaterial(s.getString("icon", "STRUCTURE_BLOCK"));
        List<LootPoint> loot = new ArrayList<>();
        for (Map<?, ?> m : s.getMapList("loot")) {
            int[] at = at(m.get("at"));
            if (at != null) {
                loot.add(new LootPoint(at[0], at[1], at[2], String.valueOf(m.get("table") == null ? "" : m.get("table"))));
            }
        }
        List<MobPoint> mobs = new ArrayList<>();
        for (Map<?, ?> m : s.getMapList("mobs")) {
            int[] at = at(m.get("at"));
            if (at != null && m.get("mob") != null) {
                mobs.add(new MobPoint(at[0], at[1], at[2], String.valueOf(m.get("mob"))));
            }
        }
        List<PoiDef> pois = new ArrayList<>();
        for (Map<?, ?> m : s.getMapList("poi")) {
            int[] at = at(m.get("at"));
            if (at != null && m.get("id") != null) {
                String pid = String.valueOf(m.get("id")).toLowerCase(Locale.ROOT);
                Object radius = m.get("radius");
                pois.add(new PoiDef(pid, m.get("name") == null ? pid : String.valueOf(m.get("name")), at[0], at[1], at[2],
                        radius instanceof Number num ? Math.max(1, num.intValue()) : 8, Boolean.TRUE.equals(m.get("hidden"))));
            }
        }
        List<Connector> connectors = new ArrayList<>();
        for (Map<?, ?> m : s.getMapList("connectors")) {
            int[] at = at(m.get("at"));
            if (at != null && m.get("facing") != null) {
                connectors.add(new Connector(at[0], at[1], at[2], String.valueOf(m.get("facing")).toLowerCase(Locale.ROOT)));
            }
        }
        return new TemplateMeta(s.getString("name", id), s.getString("description", ""), s.getString("category", "misc"),
                icon == null ? Material.STRUCTURE_BLOCK : icon, !"place".equalsIgnoreCase(s.getString("air", "skip")),
                s.getInt("ground-offset", 0), natural, protect, s.getString("greeting", ""), s.getString("farewell", ""),
                Math.max(0, s.getInt("regen-minutes", 0)), loot, mobs, pois, connectors);
    }

    public static TemplateMeta load(String id, java.io.File file) {
        if (!file.isFile()) {
            return defaults(id);
        }
        return parse(id, YamlConfiguration.loadConfiguration(file));
    }

    private static List<String> lower(List<String> in) {
        List<String> out = new ArrayList<>();
        for (String s : in) {
            String v = s.toLowerCase(Locale.ROOT);
            out.add(v.startsWith("minecraft:") ? v.substring(10) : v);
        }
        return out;
    }

    private static int[] at(Object o) {
        if (o instanceof List<?> l && l.size() == 3 && l.stream().allMatch(v -> v instanceof Number)) {
            return new int[]{((Number) l.get(0)).intValue(), ((Number) l.get(1)).intValue(), ((Number) l.get(2)).intValue()};
        }
        return null;
    }

    /** Writes the parts the recorder fills in; settings an admin added by hand are written back unchanged by {@link #toYaml}. */
    public YamlConfiguration toYaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("name", name);
        y.set("description", description);
        y.set("category", category);
        y.set("icon", icon.name());
        y.set("air", skipAir ? "skip" : "place");
        y.set("ground-offset", groundOffset);
        y.set("natural.enabled", natural.enabled());
        y.set("natural.chance", natural.chance());
        y.set("natural.weight", natural.weight());
        y.set("natural.biomes", natural.biomes());
        y.set("natural.worlds", natural.worlds());
        y.set("natural.min-spawn-distance", natural.minSpawnDistance());
        y.set("natural.max-spawn-distance", natural.maxSpawnDistance());
        y.set("natural.spacing", natural.spacing());
        y.set("natural.max-slope", natural.maxSlope());
        for (Map.Entry<String, Boolean> e : protect.entrySet()) {
            y.set("protect." + e.getKey(), e.getValue());
        }
        y.set("greeting", greeting);
        y.set("farewell", farewell);
        y.set("regen-minutes", regenMinutes);
        y.set("loot", loot.stream().map(l -> Map.of("at", List.of(l.x(), l.y(), l.z()), "table", l.table())).toList());
        y.set("mobs", mobs.stream().map(m -> Map.of("at", List.of(m.x(), m.y(), m.z()), "mob", m.mob())).toList());
        y.set("poi", pois.stream().map(p -> Map.of("id", p.id(), "name", p.name(), "at", List.of(p.x(), p.y(), p.z()),
                "radius", p.radius(), "hidden", p.hidden())).toList());
        y.set("connectors", connectors.stream().map(c -> Map.of("at", List.of(c.x(), c.y(), c.z()), "facing", c.facing())).toList());
        return y;
    }
}
