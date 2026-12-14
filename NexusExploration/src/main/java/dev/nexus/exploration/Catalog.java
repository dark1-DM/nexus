package dev.nexus.exploration;

import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Codex pages, landmarks and relics as written in codex.yml and relics.yml. */
public final class Catalog {

    public record Landmark(String world, int x, int z, int radius, int minY, int maxY) {
        public boolean contains(String w, double px, double py, double pz) {
            double dx = px - x;
            double dz = pz - z;
            return world.equals(w) && dx * dx + dz * dz <= (double) radius * radius && py >= minY && py <= maxY;
        }
    }

    public record Entry(String key, String name, String description, Landmark landmark) {
        public String category() {
            int i = key.indexOf(':');
            return i < 0 ? "misc" : key.substring(0, i);
        }
    }

    public record Page(String id, String name, Material icon, String description, List<Entry> entries, RewardBundle reward) {
    }

    public record RelicDef(String id, String name, Material material, List<String> lore, String structure, String poi, String world, int x, int y, int z,
                           String hint) {
        public boolean fixed() {
            return world != null && !world.isBlank();
        }
    }

    private final Map<String, Page> pages = new LinkedHashMap<>();
    private final Map<String, RelicDef> relics = new LinkedHashMap<>();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, List<Page>> pagesByKey = new LinkedHashMap<>();

    public static Catalog load(ConfigurationSection codex, ConfigurationSection relicSection, Logger log) {
        Catalog c = new Catalog();
        if (codex != null) {
            for (String id : codex.getKeys(false)) {
                ConfigurationSection s = codex.getConfigurationSection(id);
                if (s == null) {
                    continue;
                }
                Material icon = Material.matchMaterial(s.getString("icon", "BOOK"));
                List<Entry> list = new ArrayList<>();
                for (Map<?, ?> m : s.getMapList("entries")) {
                    Object key = m.get("key");
                    if (key == null) {
                        continue;
                    }
                    Landmark lm = null;
                    if (m.get("landmark") instanceof Map<?, ?> l) {
                        lm = new Landmark(str(l.get("world"), "world"), num(l.get("x"), 0), num(l.get("z"), 0), Math.max(2, num(l.get("radius"), 24)),
                                num(l.get("min-y"), -64), num(l.get("max-y"), 320));
                    }
                    list.add(new Entry(String.valueOf(key).toLowerCase(Locale.ROOT), str(m.get("name"), String.valueOf(key)), str(m.get("description"), ""), lm));
                }
                ConfigurationSection reward = s.getConfigurationSection("reward");
                c.pages.put(id.toLowerCase(Locale.ROOT), new Page(id.toLowerCase(Locale.ROOT), s.getString("name", id), icon == null ? Material.BOOK : icon,
                        s.getString("description", ""), List.copyOf(list), reward == null ? RewardBundle.EMPTY : RewardBundle.parse(reward, log)));
            }
        }
        if (relicSection != null) {
            for (String id : relicSection.getKeys(false)) {
                ConfigurationSection s = relicSection.getConfigurationSection(id);
                if (s == null) {
                    continue;
                }
                Material m = Material.matchMaterial(s.getString("material", "AMETHYST_SHARD"));
                c.relics.put(id.toLowerCase(Locale.ROOT), new RelicDef(id.toLowerCase(Locale.ROOT), s.getString("name", id), m == null ? Material.AMETHYST_SHARD : m,
                        s.getStringList("lore"), s.getString("structure", ""), s.getString("poi", ""), s.getString("world", ""), s.getInt("x"), s.getInt("y"),
                        s.getInt("z"), s.getString("hint", "")));
            }
        }
        for (Page p : c.pages.values()) {
            for (Entry e : p.entries()) {
                c.entries.putIfAbsent(e.key(), e);
                c.pagesByKey.computeIfAbsent(e.key(), k -> new ArrayList<>()).add(p);
            }
        }
        return c;
    }

    private static String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    private static int num(Object o, int def) {
        return o instanceof Number n ? n.intValue() : def;
    }

    public List<Page> pages() {
        return List.copyOf(pages.values());
    }

    public Page page(String id) {
        return id == null ? null : pages.get(id.toLowerCase(Locale.ROOT));
    }

    public Entry entry(String key) {
        return entries.get(key);
    }

    public List<Entry> allEntries() {
        return List.copyOf(entries.values());
    }

    public List<Page> pagesWith(String key) {
        return pagesByKey.getOrDefault(key, List.of());
    }

    public List<Entry> landmarks() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries.values()) {
            if (e.landmark() != null) {
                out.add(e);
            }
        }
        return out;
    }

    public List<RelicDef> relics() {
        return List.copyOf(relics.values());
    }

    public RelicDef relic(String id) {
        return id == null ? null : relics.get(id.toLowerCase(Locale.ROOT));
    }
}
