package dev.nexus.forge;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Everything from config.yml and forge.yml that the forge needs, parsed once per reload. */
public record ForgeSettings(int maxLevel, List<Double> chances, List<Double> moneyCosts, Material upgradeMaterial, int materialPerLevel,
                            List<FailureRule> failureRules, double pityPerFail, double pityCap, double weaponPerLevel, double armorPerLevel,
                            Map<Attribute, Double> caps, List<Quality> qualities, Map<ForgeCategory, Integer> maxSockets,
                            List<ModDef> mods, Map<String, GemDef> gems, Map<String, SetDef> sets, double reforgeCost, double socketCost,
                            double extractCost, double extractKeep, double repairPerPercent, boolean requireStation, int stationRadius,
                            Map<ForgeCategory, List<SalvageOut>> salvage, Material charmMaterial, String charmName, double setCap) {

    public enum Failure { NONE, DOWNGRADE, BREAK }

    public record FailureRule(int from, Failure result) {
    }

    public record Quality(String id, String name, String color, int weight, double multiplier, int sockets, int modifiers) {
    }

    public record ModDef(String id, String name, Attribute attribute, double min, double max, ForgeCategory category, int weight) {
    }

    public record GemDef(String id, String name, Material material, Attribute attribute, double amount, ForgeCategory category, String color) {
    }

    public record SetBonus(int pieces, Attribute attribute, double amount, AttributeModifier.Operation operation, String text) {
    }

    public record SetDef(String id, String name, List<String> items, List<SetBonus> bonuses) {
    }

    public record SalvageOut(Material material, int min, int max) {
    }

    public Failure failureAt(int level) {
        Failure out = Failure.NONE;
        for (FailureRule r : failureRules) {
            if (level >= r.from()) {
                out = r.result();
            }
        }
        return out;
    }

    public double chanceAt(int level) {
        return chances.get(Math.min(level, chances.size() - 1));
    }

    public double moneyAt(int level) {
        return moneyCosts.get(Math.min(level, moneyCosts.size() - 1));
    }

    public Quality quality(String id) {
        for (Quality q : qualities) {
            if (q.id().equals(id)) {
                return q;
            }
        }
        return qualities.get(0);
    }

    public static ForgeSettings load(ConfigFile c, ConfigFile defs, Logger log) {
        int max = Math.max(1, Math.min(20, c.getInt("upgrade.max-level", 10)));
        List<Double> chances = numbers(c.raw().getList("upgrade.chances"), List.of(100.0, 95.0, 90.0, 80.0, 70.0, 55.0, 40.0, 30.0, 20.0, 10.0));
        List<Double> costs = numbers(c.raw().getList("upgrade.money-costs"), List.of(100.0));
        List<FailureRule> rules = new ArrayList<>();
        for (Map<?, ?> m : c.raw().getMapList("upgrade.failure")) {
            try {
                rules.add(new FailureRule(((Number) m.get("from")).intValue(), Failure.valueOf(String.valueOf(m.get("result")).toUpperCase(Locale.ROOT))));
            } catch (RuntimeException e) {
                log.warning("upgrade.failure: an entry is not usable and was skipped: " + m);
            }
        }
        rules.sort(java.util.Comparator.comparingInt(FailureRule::from));
        Map<Attribute, Double> caps = new LinkedHashMap<>();
        ConfigurationSection capSec = c.getSection("caps");
        if (capSec != null) {
            for (String k : capSec.getKeys(false)) {
                Attribute a = attribute(k);
                if (a != null) {
                    caps.put(a, capSec.getDouble(k));
                } else {
                    log.warning("caps." + k + ": unknown attribute; skipped.");
                }
            }
        }
        List<Quality> qualities = new ArrayList<>();
        ConfigurationSection qs = c.getSection("quality");
        if (qs != null) {
            for (String id : qs.getKeys(false)) {
                ConfigurationSection q = qs.getConfigurationSection(id);
                if (q != null) {
                    qualities.add(new Quality(id, q.getString("name", id), q.getString("color", "<gray>"), Math.max(1, q.getInt("weight", 1)),
                            q.getDouble("multiplier", 1.0), Math.max(0, q.getInt("sockets", 0)), Math.max(0, q.getInt("modifiers", 0))));
                }
            }
        }
        if (qualities.isEmpty()) {
            qualities.add(new Quality("normal", "Normal", "<gray>", 1, 1.0, 0, 0));
        }
        Map<ForgeCategory, Integer> sockets = new LinkedHashMap<>();
        for (ForgeCategory cat : ForgeCategory.values()) {
            sockets.put(cat, Math.max(0, Math.min(4, c.getInt("sockets.max." + cat.name().toLowerCase(Locale.ROOT), 0))));
        }
        List<ModDef> mods = new ArrayList<>();
        ConfigurationSection ms = defs.getSection("modifiers");
        if (ms != null) {
            for (String id : ms.getKeys(false)) {
                ConfigurationSection m = ms.getConfigurationSection(id);
                Attribute a = m == null ? null : attribute(m.getString("attribute", ""));
                ForgeCategory cat = m == null ? null : category(m.getString("category", ""));
                if (a == null || cat == null) {
                    log.warning("modifiers." + id + ": needs a known attribute and a category (WEAPON, ARMOR, TOOL); skipped.");
                    continue;
                }
                mods.add(new ModDef(id.toLowerCase(Locale.ROOT), m.getString("name", id), a, m.getDouble("min", 0.1), m.getDouble("max", 0.5), cat,
                        Math.max(1, m.getInt("weight", 10))));
            }
        }
        Map<String, GemDef> gems = new LinkedHashMap<>();
        ConfigurationSection gs = defs.getSection("gems");
        if (gs != null) {
            for (String id : gs.getKeys(false)) {
                ConfigurationSection g = gs.getConfigurationSection(id);
                Attribute a = g == null ? null : attribute(g.getString("attribute", ""));
                Material mat = g == null ? null : Material.matchMaterial(g.getString("material", ""));
                ForgeCategory cat = g == null ? null : category(g.getString("category", ""));
                if (a == null || mat == null || cat == null) {
                    log.warning("gems." + id + ": needs material, attribute and category; skipped.");
                    continue;
                }
                gems.put(id.toLowerCase(Locale.ROOT), new GemDef(id.toLowerCase(Locale.ROOT), g.getString("name", id), mat, a, g.getDouble("amount", 1), cat,
                        g.getString("color", "<white>")));
            }
        }
        Map<String, SetDef> sets = new LinkedHashMap<>();
        ConfigurationSection ss = defs.getSection("sets");
        if (ss != null) {
            for (String id : ss.getKeys(false)) {
                ConfigurationSection s = ss.getConfigurationSection(id);
                if (s == null) {
                    continue;
                }
                List<SetBonus> bonuses = new ArrayList<>();
                for (Map<?, ?> b : s.getMapList("bonuses")) {
                    Attribute a = attribute(String.valueOf(b.get("attribute")));
                    if (a == null || !(b.get("pieces") instanceof Number pieces) || !(b.get("amount") instanceof Number amount)) {
                        log.warning("sets." + id + ".bonuses: an entry needs pieces, attribute and amount; skipped.");
                        continue;
                    }
                    AttributeModifier.Operation op = AttributeModifier.Operation.ADD_NUMBER;
                    if (b.get("operation") != null) {
                        try {
                            op = AttributeModifier.Operation.valueOf(String.valueOf(b.get("operation")).toUpperCase(Locale.ROOT));
                        } catch (IllegalArgumentException e) {
                            log.warning("sets." + id + ".bonuses: unknown operation " + b.get("operation") + "; using ADD_NUMBER.");
                        }
                    }
                    bonuses.add(new SetBonus(pieces.intValue(), a, amount.doubleValue(), op, (b.get("text") == null ? "" : String.valueOf(b.get("text")))));
                }
                List<String> items = new ArrayList<>();
                for (String i : s.getStringList("items")) {
                    items.add(i.toLowerCase(Locale.ROOT));
                }
                sets.put(id.toLowerCase(Locale.ROOT), new SetDef(id.toLowerCase(Locale.ROOT), s.getString("name", id), List.copyOf(items), List.copyOf(bonuses)));
            }
        }
        Map<ForgeCategory, List<SalvageOut>> salvage = new LinkedHashMap<>();
        for (ForgeCategory cat : ForgeCategory.values()) {
            List<SalvageOut> outs = new ArrayList<>();
            for (Map<?, ?> m : c.raw().getMapList("salvage." + cat.name().toLowerCase(Locale.ROOT))) {
                Material mat = Material.matchMaterial(String.valueOf(m.get("material")));
                if (mat != null) {
                    int min = m.get("min") instanceof Number n ? n.intValue() : 1;
                    int mx = m.get("max") instanceof Number n ? n.intValue() : min;
                    outs.add(new SalvageOut(mat, Math.max(0, min), Math.max(min, mx)));
                }
            }
            salvage.put(cat, List.copyOf(outs));
        }
        Material up = Material.matchMaterial(c.getString("upgrade.material", "IRON_INGOT"));
        Material charm = Material.matchMaterial(c.getString("protection.material", "PAPER"));
        return new ForgeSettings(max, List.copyOf(chances), List.copyOf(costs), up == null ? Material.IRON_INGOT : up,
                Math.max(0, c.getInt("upgrade.material-per-level", 2)), List.copyOf(rules), Math.max(0, c.getDouble("upgrade.pity-per-fail", 2)),
                Math.max(0, c.getDouble("upgrade.pity-cap", 20)), c.getDouble("upgrade.weapon-damage-per-level", 0.5), c.getDouble("upgrade.armor-per-level", 0.4),
                Map.copyOf(caps), List.copyOf(qualities), Map.copyOf(sockets), List.copyOf(mods), Map.copyOf(gems), Map.copyOf(sets),
                Math.max(0, c.getDouble("reforge.cost", 250)), Math.max(0, c.getDouble("sockets.insert-cost", 50)), Math.max(0, c.getDouble("sockets.extract-cost", 100)),
                Math.max(0, Math.min(1, c.getDouble("sockets.extract-keep-chance", 0.5))), Math.max(0, c.getDouble("repair.cost-per-percent", 2)),
                c.getBoolean("station.required", false), Math.max(1, c.getInt("station.radius", 6)), Map.copyOf(salvage),
                charm == null ? Material.PAPER : charm, c.getString("protection.name", "<#FFB84D>Protection Charm"), Math.max(0, c.getDouble("caps-set-total", 6)));
    }

    private static List<Double> numbers(List<?> raw, List<Double> def) {
        if (raw == null || raw.isEmpty()) {
            return def;
        }
        List<Double> out = new ArrayList<>();
        for (Object o : raw) {
            if (o instanceof Number n) {
                out.add(n.doubleValue());
            }
        }
        return out.isEmpty() ? def : out;
    }

    public static Attribute attribute(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String key = name.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key));
    }

    public static ForgeCategory category(String name) {
        try {
            return ForgeCategory.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
