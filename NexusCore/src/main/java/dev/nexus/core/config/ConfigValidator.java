package dev.nexus.core.config;

import dev.nexus.core.item.ItemParser;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks every loaded Nexus config file for mistakes that would otherwise only show up as odd behaviour in game:
 * files that failed to load, settings with the wrong type, unknown settings (usually typos), unknown item materials and
 * unknown sounds. Used by {@code /nexus validate}. Read only: it never changes a file.
 *
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class ConfigValidator {

    public enum Level { ERROR, WARNING }

    /** One finding. {@code path} is the YAML key, or empty for the whole file. */
    public record Issue(Level level, String plugin, String file, String path, String message) {
        @Override
        public String toString() {
            return level + " " + plugin + "/" + file + (path.isEmpty() ? "" : " @ " + path) + ": " + message;
        }
    }

    private static final Pattern PRESET = Pattern.compile("[a-z0-9-]+");

    private ConfigValidator() {
    }

    public static List<Issue> validate(Collection<ConfigFile> files) {
        List<Issue> out = new ArrayList<>();
        for (ConfigFile file : files) {
            out.addAll(validate(file));
        }
        out.sort((a, b) -> a.level() != b.level() ? a.level().compareTo(b.level()) : 0);
        return out;
    }

    public static List<Issue> validate(ConfigFile file) {
        List<Issue> out = new ArrayList<>();
        String plugin = file.plugin().getName();
        String name = file.path();
        if (file.error() != null) {
            out.add(new Issue(Level.ERROR, plugin, name, "", "could not be loaded (" + file.error()
                    + "); the plugin is using its previous or built-in settings"));
            return out;
        }
        YamlConfiguration user = file.raw();
        YamlConfiguration defaults = file.defaults();
        if (file.mergesDefaults() && defaults != null) {
            checkAgainstDefaults(user, defaults, plugin, name, out);
        }
        checkValues(user, plugin, name, out);
        return out;
    }

    private static void checkAgainstDefaults(YamlConfiguration user, YamlConfiguration defaults, String plugin, String file,
                                             List<Issue> out) {
        for (String key : user.getKeys(true)) {
            if (key.equals(ConfigFile.VERSION_KEY) || !user.contains(key, true)) {
                continue;
            }
            Object value = user.get(key);
            if (defaults.contains(key, true)) {
                Object def = defaults.get(key);
                String problem = typeProblem(def, value);
                if (problem != null) {
                    out.add(new Issue(Level.ERROR, plugin, file, key, problem + " (found '" + shorten(value)
                            + "'); the plugin uses its default (" + shorten(def) + ") instead"));
                }
                continue;
            }
            // Unknown key. Only report it inside a section of plain settings, never inside a map users fill with
            // their own entries (ranks, kits, per-world limits...).
            int dot = key.lastIndexOf('.');
            String parent = dot < 0 ? "" : key.substring(0, dot);
            ConfigurationSection defParent = parent.isEmpty() ? defaults : defaults.getConfigurationSection(parent);
            // Children of an unknown key aren't reported again: their parent isn't in the defaults.
            if (defParent == null || !isSettingsSection(defParent)) {
                continue;
            }
            String leaf = dot < 0 ? key : key.substring(dot + 1);
            String hint = closest(leaf, defParent.getKeys(false));
            out.add(new Issue(Level.WARNING, plugin, file, key, "is not a known setting and is ignored"
                    + (hint == null ? "" : "; did you mean '" + (parent.isEmpty() ? "" : parent + ".") + hint + "'?")));
        }
    }

    /** A section whose defaults are all plain values or settings sections, i.e. not a list of user entries. */
    private static boolean isSettingsSection(ConfigurationSection section) {
        Set<String> keys = section.getKeys(false);
        if (keys.isEmpty()) {
            return false; // an empty map like "world-limits: {}" is meant to be filled by the user
        }
        int sections = 0;
        for (String k : keys) {
            if (section.isConfigurationSection(k)) {
                sections++;
            }
        }
        // All children are sections: most likely entries (kits, warps, ranks), not settings.
        return sections < keys.size();
    }

    private static String typeProblem(Object def, Object value) {
        if (def == null || value == null || def instanceof ConfigurationSection) {
            return null;
        }
        if (def instanceof Boolean && !(value instanceof Boolean)) {
            return "should be true or false";
        }
        if (def instanceof Number && !(value instanceof Number)) {
            return "should be a number";
        }
        if (def instanceof List && !(value instanceof List)) {
            return "should be a list";
        }
        if (def instanceof String && (value instanceof ConfigurationSection || value instanceof List)) {
            return "should be a single value";
        }
        return null;
    }

    private static void checkValues(YamlConfiguration user, String plugin, String file, List<Issue> out) {
        for (String key : user.getKeys(true)) {
            if (!user.contains(key, true) || user.isConfigurationSection(key)) {
                continue;
            }
            String leaf = key.substring(key.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            Object raw = user.get(key);
            if (!(raw instanceof String value) || value.isBlank() || value.contains("{") || value.contains("<")
                    || value.contains("%")) {
                continue; // placeholders are filled in at run time
            }
            if (leaf.equals("material") || leaf.endsWith("-material")) {
                if (ItemParser.parseMaterial(value) == null) {
                    out.add(new Issue(Level.ERROR, plugin, file, key, "'" + value + "' is not an item material; BARRIER is shown instead"));
                }
            } else if (leaf.equals("sound") || leaf.endsWith("-sound")) {
                String problem = soundProblem(value);
                if (problem != null) {
                    out.add(new Issue(Level.WARNING, plugin, file, key, problem));
                }
            }
        }
    }

    /** Mirrors how {@link dev.nexus.core.util.SoundUtil} reads sounds. Sound names from sounds.yml and resource packs are not checked. */
    static String soundProblem(String value) {
        String id = value.trim().split("\\|")[0].trim();
        if (id.equalsIgnoreCase("none") || PRESET.matcher(id).matches()) {
            return null; // "none" or a named sound from NexusCore's sounds section
        }
        if (id.indexOf('.') < 0 && id.indexOf(':') < 0) {
            id = id.toLowerCase(Locale.ROOT).replace('_', '.');
        }
        NamespacedKey key = NamespacedKey.fromString(id.toLowerCase(Locale.ROOT));
        if (key == null) {
            return "'" + value + "' is not a valid sound id";
        }
        if (!key.getNamespace().equals(NamespacedKey.MINECRAFT)) {
            return null; // resource pack sound
        }
        try {
            if (Registry.SOUND_EVENT.get(key) == null) {
                return "'" + value + "' is not a Minecraft sound; nothing will play";
            }
        } catch (RuntimeException e) {
            return null; // registry not available (tests without a server)
        }
        return null;
    }

    private static String closest(String word, Set<String> candidates) {
        String best = null;
        int bestDistance = 3;
        for (String c : candidates) {
            int d = distance(word.toLowerCase(Locale.ROOT), c.toLowerCase(Locale.ROOT));
            if (d < bestDistance) {
                bestDistance = d;
                best = c;
            }
        }
        return best;
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    private static String shorten(Object value) {
        String s = String.valueOf(value);
        return s.length() > 40 ? s.substring(0, 37) + "..." : s;
    }
}
