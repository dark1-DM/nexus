package dev.nexus.mines;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

/** What a mine is filled with: weighted blocks, rich veins and the pickaxe tier each ore needs. */
public final class MineTable {

    public record Vein(String id, Material block, double chance, int minSize, int maxSize) {
    }

    private final String id;
    private final List<Material> blocks = new ArrayList<>();
    private final List<Double> weights = new ArrayList<>();
    private double total;
    private final List<Vein> veins = new ArrayList<>();
    private final Map<Material, Integer> tiers = new LinkedHashMap<>();

    public MineTable(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public void add(Material m, double weight) {
        blocks.add(m);
        weights.add(weight);
        total += weight;
    }

    public List<Vein> veins() {
        return veins;
    }

    public Map<Material, Integer> tiers() {
        return tiers;
    }

    public boolean isEmpty() {
        return blocks.isEmpty() || total <= 0;
    }

    public Material pick(Random r) {
        double x = r.nextDouble() * total;
        for (int i = 0; i < blocks.size(); i++) {
            x -= weights.get(i);
            if (x < 0) {
                return blocks.get(i);
            }
        }
        return blocks.get(blocks.size() - 1);
    }

    /** Every material the table can place (blocks and veins). */
    public java.util.Set<Material> materials() {
        java.util.Set<Material> out = new java.util.HashSet<>(blocks);
        for (Vein v : veins) {
            out.add(v.block());
        }
        return out;
    }

    public int tierOf(Material m) {
        return tiers.getOrDefault(m, 0);
    }

    public static Map<String, MineTable> load(ConfigurationSection root, Logger log) {
        Map<String, MineTable> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_]{1,32}")) {
                continue;
            }
            MineTable t = new MineTable(id);
            ConfigurationSection b = s.getConfigurationSection("blocks");
            if (b != null) {
                for (String k : b.getKeys(false)) {
                    Material m = Material.matchMaterial(k);
                    if (m == null || !m.isBlock() || b.getDouble(k) <= 0) {
                        log.warning("Mine table " + id + ": ignoring block " + k);
                        continue;
                    }
                    t.add(m, b.getDouble(k));
                }
            }
            ConfigurationSection v = s.getConfigurationSection("veins");
            if (v != null) {
                for (String k : v.getKeys(false)) {
                    ConfigurationSection vs = v.getConfigurationSection(k);
                    Material m = vs == null ? null : Material.matchMaterial(vs.getString("block", ""));
                    if (m == null || !m.isBlock()) {
                        log.warning("Mine table " + id + ": ignoring vein " + k);
                        continue;
                    }
                    int min = Math.max(1, vs.getInt("size.min", 3));
                    t.veins.add(new Vein(k, m, Math.max(0, Math.min(1, vs.getDouble("chance", 0.001))), min, Math.max(min, vs.getInt("size.max", min + 2))));
                }
            }
            ConfigurationSection tr = s.getConfigurationSection("tiers");
            if (tr != null) {
                for (String k : tr.getKeys(false)) {
                    Material m = Material.matchMaterial(k.toUpperCase(Locale.ROOT));
                    if (m != null) {
                        t.tiers.put(m, Math.max(0, tr.getInt(k)));
                    }
                }
            }
            if (t.isEmpty()) {
                log.warning("Mine table " + id + " has no blocks and is ignored.");
                continue;
            }
            out.put(id, t);
        }
        return out;
    }
}
