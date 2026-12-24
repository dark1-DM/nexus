package dev.nexus.menus.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Reads the setting definitions of a plugin from a {@code settings.yml}.
 * <pre>
 * file: config.yml            # optional, default config.yml
 * settings:
 *   - key: homes.default-limit
 *     name: Default home limit
 *     category: Limits
 *     type: whole             # switch, whole, decimal, text or choice
 *     min: 0
 *     max: 100
 *     example: 3
 *     description: ...
 *     effect: ...
 *     apply: live             # live, reload or restart
 * </pre>
 * The settings are a list because a YAML key with dots would be read as a path. A definition is only used when its key exists in the plugin's bundled defaults and the default has the declared type;
 * anything else is reported and skipped, so the menu never offers a setting that does not exist. Keys that look like
 * credentials are never accepted.
 */
public final class SettingDefinitions {

    private static final Pattern SECRET = Pattern.compile("(?i).*(password|passwd|secret|token|api-?key|credential|private-key).*");

    private SettingDefinitions() {
    }

    /**
     * @param plugin   plugin the settings belong to
     * @param defaults the plugin's bundled default file for {@code file}, used for default values and type checks
     */
    public static List<Setting> parse(String plugin, YamlConfiguration source, YamlConfiguration defaults, Logger log) {
        List<Setting> out = new ArrayList<>();
        String file = source.getString("file", "config.yml");
        List<java.util.Map<?, ?>> entries = source.getMapList("settings");
        for (java.util.Map<?, ?> entry : entries) {
            ConfigurationSection s = new MemoryConfiguration();
            entry.forEach((k, v) -> s.set(String.valueOf(k).replace('.', '_'), v));
            String key = String.valueOf(entry.get("key")).strip();
            String where = plugin + " settings.yml '" + key + "'";
            if (entry.get("key") == null || key.isEmpty()) {
                log.warning(where + ": an entry without a key; skipped.");
                continue;
            }
            if (out.stream().anyMatch(o -> o.key().equals(key))) {
                log.warning(where + ": defined twice; the second one is skipped.");
                continue;
            }
            if (SECRET.matcher(key).matches()) {
                log.warning(where + ": settings that hold credentials are not editable here; skipped.");
                continue;
            }
            Setting.Type type = enumOf(Setting.Type.class, s.getString("type"));
            Setting.Apply apply = enumOf(Setting.Apply.class, s.getString("apply", "reload"));
            if (type == null || apply == null) {
                log.warning(where + ": unknown type or apply; skipped.");
                continue;
            }
            String name = s.getString("name", "").strip();
            String description = s.getString("description", "").strip();
            if (name.isEmpty() || description.isEmpty()) {
                log.warning(where + ": a name and a description are required; skipped.");
                continue;
            }
            Object def = defaults == null ? null : defaults.get(key);
            if (def == null || defaults.isConfigurationSection(key)) {
                log.warning(where + ": the key is not in the bundled " + file + "; skipped.");
                continue;
            }
            if (!matches(type, def)) {
                log.warning(where + ": the default value " + def + " is not a " + type.name().toLowerCase(Locale.ROOT) + "; skipped.");
                continue;
            }
            Double min = s.contains("min") ? s.getDouble("min") : null;
            Double max = s.contains("max") ? s.getDouble("max") : null;
            if (min != null && max != null && min > max) {
                log.warning(where + ": min is above max; skipped.");
                continue;
            }
            List<String> options = s.getStringList("options");
            if (type == Setting.Type.CHOICE && (options.isEmpty() || options.stream().noneMatch(o -> o.equalsIgnoreCase(String.valueOf(def))))) {
                log.warning(where + ": a choice needs options that include the default; skipped.");
                continue;
            }
            Setting setting = new Setting(plugin, file, key, name, s.getString("category", "General").strip(), description,
                    s.getString("effect", "").strip(), s.getString("example", String.valueOf(def)).strip(), type, min, max, options,
                    Math.max(1, s.getInt("max-length", 64)), apply, def);
            if (SettingParser.parse(setting, String.valueOf(def)).ok() || type == Setting.Type.TEXT) {
                out.add(setting);
            } else {
                log.warning(where + ": the default value " + def + " is outside the declared range; skipped.");
            }
        }
        out.sort(Comparator.comparing(Setting::category).thenComparing(Setting::name));
        return out;
    }

    private static boolean matches(Setting.Type type, Object value) {
        return switch (type) {
            case SWITCH -> value instanceof Boolean;
            case WHOLE -> value instanceof Integer || value instanceof Long;
            case DECIMAL -> value instanceof Number;
            case TEXT, CHOICE -> value instanceof String;
        };
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String text) {
        if (text == null) {
            return null;
        }
        for (E e : type.getEnumConstants()) {
            if (e.name().equalsIgnoreCase(text.strip())) {
                return e;
            }
        }
        return null;
    }
}
