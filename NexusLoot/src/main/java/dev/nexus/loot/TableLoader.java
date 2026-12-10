package dev.nexus.loot;

import dev.nexus.core.reward.RewardBundle;
import dev.nexus.loot.distribution.DistributionMode;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/** Reads tables from YAML. Bad tables and entries are logged and skipped, never thrown. */
public final class TableLoader {

    private TableLoader() {
    }

    public static Map<String, LootTable> load(ConfigurationSection tables, Logger log) {
        Map<String, LootTable> out = new LinkedHashMap<>();
        if (tables == null) {
            return out;
        }
        for (String id : tables.getKeys(false)) {
            ConfigurationSection s = tables.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            if (!id.matches("[a-z0-9][a-z0-9_-]{0,47}")) {
                log.warning("Loot table '" + id + "' skipped: ids use lower-case letters, digits, - and _.");
                continue;
            }
            List<LootEntry> entries = entries(s, "entries", id, log);
            List<LootEntry> guaranteed = entries(s, "guaranteed", id, log);
            Map<String, Integer> pity = new LinkedHashMap<>();
            ConfigurationSection p = s.getConfigurationSection("pity");
            if (p != null) {
                for (String entry : p.getKeys(false)) {
                    int after = p.getInt(entry);
                    if (after > 0 && entries.stream().anyMatch(e -> e.id().equals(entry))) {
                        pity.put(entry, after);
                    } else {
                        log.warning("Loot table '" + id + "': pity for '" + entry + "' ignored (needs a positive number and an existing entry).");
                    }
                }
            }
            out.put(id, new LootTable(id, Range.parse(s.get("rolls"), Range.ONE), Math.max(0, s.getDouble("bonus-rolls-per-luck", 0)),
                    guaranteed, entries, pity, DistributionMode.parse(s.getString("distribution"), DistributionMode.PERSONAL)));
        }
        return out;
    }

    private static List<LootEntry> entries(ConfigurationSection table, String path, String tableId, Logger log) {
        List<LootEntry> out = new ArrayList<>();
        ConfigurationSection sec = table.getConfigurationSection(path);
        if (sec == null) {
            return out;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection e = sec.getConfigurationSection(id);
            if (e == null) {
                continue;
            }
            double weight = e.getDouble("weight", 1);
            if (weight < 0 || Double.isNaN(weight)) {
                log.warning("Loot table '" + tableId + "', entry '" + id + "' skipped: negative weight.");
                continue;
            }
            String nested = e.getString("table");
            RewardBundle reward = nested != null ? RewardBundle.EMPTY : RewardBundle.parse(e.getConfigurationSection("reward"), log);
            if (nested == null && reward.isEmpty()) {
                log.warning("Loot table '" + tableId + "', entry '" + id + "' has no reward and no nested table.");
            }
            out.add(new LootEntry(id, weight, e.getDouble("luck-weight", 0), Range.parse(e.get("count"), Range.ONE), reward, nested,
                    Conditions.parse(e.getConfigurationSection("conditions"))));
        }
        return out;
    }
}
