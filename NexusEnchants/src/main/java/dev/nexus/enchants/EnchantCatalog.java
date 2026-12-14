package dev.nexus.enchants;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** The enchantments from enchants.yml. Entries that cannot be used are logged and skipped. */
public final class EnchantCatalog {

    private final Map<String, EnchantDef> byId;

    private EnchantCatalog(Map<String, EnchantDef> byId) {
        this.byId = byId;
    }

    public static EnchantCatalog load(ConfigFile file, Logger log) {
        Map<String, EnchantDef> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("enchants");
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                if (s == null) {
                    continue;
                }
                String key = id.toLowerCase(Locale.ROOT);
                if (!key.matches("[a-z0-9_]{1,32}")) {
                    log.warning("enchants." + id + ": the id may only use letters, digits and underscores (up to 32); skipped.");
                    continue;
                }
                EnchantEffect effect;
                try {
                    effect = EnchantEffect.valueOf(s.getString("effect", "").trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning("enchants." + id + ": unknown effect '" + s.getString("effect") + "'; skipped.");
                    continue;
                }
                int max = Math.max(1, Math.min(10, s.getInt("max-level", 1)));
                List<Double> values = new ArrayList<>();
                for (Object o : s.getList("values", List.of())) {
                    if (o instanceof Number n) {
                        values.add(n.doubleValue());
                    }
                }
                Set<String> targets = new LinkedHashSet<>();
                for (String t : s.getStringList("applies-to")) {
                    String up = t.trim().toUpperCase(Locale.ROOT);
                    if (Targets.KNOWN.contains(up)) {
                        targets.add(up);
                    } else {
                        log.warning("enchants." + id + ".applies-to: unknown group '" + t + "'; ignored.");
                    }
                }
                Set<String> conflicts = new LinkedHashSet<>();
                for (String c : s.getStringList("conflicts")) {
                    conflicts.add(c.toLowerCase(Locale.ROOT));
                }
                out.put(key, new EnchantDef(key, s.getString("name", id), max, s.getString("rarity", "common").toLowerCase(Locale.ROOT), effect,
                        List.copyOf(values), Math.max(1, s.getInt("seconds", 5)), Set.copyOf(targets), Set.copyOf(conflicts),
                        Math.max(0, s.getInt("weight", 10)), s.getString("description", "")));
            }
        }
        return new EnchantCatalog(out);
    }

    public EnchantDef get(String id) {
        return id == null ? null : byId.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<EnchantDef> all() {
        return byId.values();
    }

    public int size() {
        return byId.size();
    }
}
