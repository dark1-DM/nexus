package dev.nexus.achievements;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.KeyFilter;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Reads achievements.yml. A bad entry is skipped with a warning; the rest still load. */
public final class AchievementCatalog {

    private final Map<String, Achievement> byId;

    private AchievementCatalog(Map<String, Achievement> byId) {
        this.byId = byId;
    }

    public static AchievementCatalog load(ConfigFile file, Logger log) {
        Map<String, Achievement> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("achievements");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                String id = key.toLowerCase(Locale.ROOT);
                ProgressType type;
                try {
                    type = ProgressType.valueOf(s.getString("type", "").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning("achievements.yml: '" + id + "' has no valid type (" + s.getString("type") + "); skipped.");
                    continue;
                }
                Material icon = Material.matchMaterial(s.getString("icon", "PAPER"));
                if (icon == null || icon.isAir()) {
                    icon = Material.PAPER;
                }
                List<String> keys = s.isList("keys") ? s.getStringList("keys") : s.contains("key") ? List.of(s.getString("key", "")) : List.of();
                out.put(id, new Achievement(id, s.getString("name", id), s.getStringList("description"), s.getString("category", "general").toLowerCase(Locale.ROOT),
                        icon, s.getBoolean("hidden", false), type, KeyFilter.parse(keys, log, "achievements.yml " + id), Math.max(1, s.getLong("amount", 1)),
                        s.getBoolean("ignore-player-placed", true), s.getStringList("requires").stream().map(r -> r.toLowerCase(Locale.ROOT)).toList(),
                        s.getString("title", ""), s.getString("badge", ""), RewardBundle.parse(s.getConfigurationSection("rewards"), log),
                        s.getBoolean("announce", true)));
            }
        }
        for (Achievement a : new ArrayList<>(out.values())) {
            for (String r : a.requires()) {
                if (!out.containsKey(r)) {
                    log.warning("achievements.yml: '" + a.id() + "' requires '" + r + "' which does not exist; it can never unlock.");
                }
            }
        }
        return new AchievementCatalog(out);
    }

    public List<Achievement> all() {
        return List.copyOf(byId.values());
    }

    public Achievement get(String id) {
        return id == null ? null : byId.get(id.toLowerCase(Locale.ROOT));
    }

    public List<String> categories() {
        return byId.values().stream().map(Achievement::category).distinct().toList();
    }

    public int size() {
        return byId.size();
    }
}
