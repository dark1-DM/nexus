package dev.nexus.warps;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A warp category from config.yml.
 *
 * @param permission needed to see and use warps in this category ("" = everyone)
 * @param staffOnly  only admins (nexuswarps.admin.server) may put warps in it
 */
public record WarpCategory(String id, String name, Material icon, String description, String permission, boolean staffOnly) {

    /** Reads {@code categories}; always contains {@code defaultId} (created if missing). */
    public static Map<String, WarpCategory> load(ConfigurationSection section, String defaultId) {
        Map<String, WarpCategory> out = new LinkedHashMap<>();
        if (section != null) {
            for (String key : section.getKeys(false)) {
                ConfigurationSection c = section.getConfigurationSection(key);
                if (c == null) {
                    continue;
                }
                String id = key.toLowerCase(Locale.ROOT);
                Material icon = Material.matchMaterial(c.getString("icon", "COMPASS"));
                out.put(id, new WarpCategory(id, c.getString("name", key), icon == null || !icon.isItem() ? Material.COMPASS : icon,
                        c.getString("description", ""), c.getString("permission", ""), c.getBoolean("staff-only", false)));
            }
        }
        out.putIfAbsent(defaultId, new WarpCategory(defaultId, defaultId, Material.COMPASS, "", "", false));
        return out;
    }
}
