package dev.nexus.farming;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

public record FarmSettings(int sweepSeconds, int saveSeconds, boolean replant, boolean returnSeed, boolean allowBoneMeal, double outOfSeasonGrowth,
                           double dryGrowth, double speedCap, int qualityCap, double yieldCap, List<String> greenhousePrefixes, List<Tier> tiers,
                           int qualityBase, int qualitySpread, boolean dropNaturally) {

    public static FarmSettings from(ConfigFile c) {
        List<Tier> tiers = new ArrayList<>();
        ConfigurationSection t = c.getSection("quality.tiers");
        if (t != null) {
            for (String id : t.getKeys(false)) {
                ConfigurationSection s = t.getConfigurationSection(id);
                if (s != null) {
                    tiers.add(new Tier(id, s.getString("name", id), s.getInt("min", 0), Math.max(0.1, s.getDouble("yield", 1.0))));
                }
            }
        }
        if (tiers.isEmpty()) {
            tiers.add(new Tier("normal", "Normal", 0, 1.0));
        }
        tiers.sort(java.util.Comparator.comparingInt(Tier::min));
        return new FarmSettings(Math.max(5, c.getInt("growth.sweep-seconds", 30)), Math.max(10, c.getInt("growth.save-seconds", 60)),
                c.getBoolean("harvest.replant", true), c.getBoolean("harvest.return-seed-when-unripe", true), c.getBoolean("growth.allow-bone-meal", false),
                Math.max(0, c.getDouble("growth.out-of-season", 0.25)), Math.max(0, c.getDouble("growth.dry-soil", 0.5)),
                Math.max(1, c.getDouble("limits.speed-bonus", 1.0)), Math.max(0, c.getInt("limits.quality-bonus", 40)), Math.max(0, c.getDouble("limits.yield-bonus", 0.5)),
                c.getStringList("greenhouse.region-prefixes"), tiers, Math.max(0, c.getInt("quality.base", 10)), Math.max(1, c.getInt("quality.spread", 60)),
                c.getBoolean("harvest.drop-naturally", true));
    }

    public Tier tierFor(int points) {
        Tier best = tiers.get(0);
        for (Tier t : tiers) {
            if (points >= t.min()) {
                best = t;
            }
        }
        return best;
    }

    public Tier tier(String id) {
        for (Tier t : tiers) {
            if (t.id().equals(id)) {
                return t;
            }
        }
        return null;
    }

    public int rank(String id) {
        for (int i = 0; i < tiers.size(); i++) {
            if (tiers.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    public static Map<String, Fertiliser> fertilisers(ConfigurationSection root, Logger log) {
        Map<String, Fertiliser> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            Material m = s == null ? null : Material.matchMaterial(s.getString("item", ""));
            if (m == null || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping fertiliser " + id + ": bad id or item.");
                continue;
            }
            out.put(id, new Fertiliser(id, s.getString("name", id), m, Math.max(0, s.getDouble("speed", 0)), Math.max(0, s.getInt("quality", 0)), Math.max(0, s.getDouble("yield", 0))));
        }
        return out;
    }

    public static Map<String, Device> devices(ConfigurationSection root, Logger log) {
        Map<String, Device> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            Material m = s == null ? null : Material.matchMaterial(s.getString("block", ""));
            Device.Kind kind;
            try {
                kind = s == null ? null : Device.Kind.valueOf(s.getString("kind", "").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                kind = null;
            }
            if (m == null || !m.isBlock() || kind == null || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping device " + id + ": needs a block material and a kind of sprinkler or scarecrow.");
                continue;
            }
            out.put(id, new Device(id, s.getString("name", id), m, kind, Math.max(1, Math.min(16, s.getInt("radius", 4))), Math.max(0, s.getDouble("amount", 0.25))));
        }
        return out;
    }
}
