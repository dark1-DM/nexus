package dev.nexus.origins;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * Changes origins.yml from in-game (the origin editor menus). Every change is checked, saved at once and the origins
 * are rebuilt and re-applied to online players; other entries and comments in origins.yml are kept.
 */
public final class OriginEditor {

    public static final String PERMISSION = "nexusorigins.admin.edit";

    private final NexusOrigins plugin;

    public OriginEditor(NexusOrigins plugin) {
        this.plugin = plugin;
    }

    private ConfigFile file() {
        return plugin.originsFile();
    }

    private void commit() {
        file().save();
        plugin.rebuildCatalog();
    }

    private static String path(String id) {
        return "origins." + id.toLowerCase(Locale.ROOT);
    }

    public boolean exists(String id) {
        return file().getSection(path(id)) != null;
    }

    public boolean create(String id) {
        String key = id.toLowerCase(Locale.ROOT);
        if (!OriginCatalog.ID.matcher(key).matches() || exists(key)) {
            return false;
        }
        String base = path(key);
        file().set(base + ".name", "<#4F8CFF>" + Character.toUpperCase(key.charAt(0)) + key.substring(1));
        file().set(base + ".icon", "PLAYER_HEAD");
        file().set(base + ".description", List.of());
        file().set(base + ".strengths", List.of());
        file().set(base + ".weaknesses", List.of());
        commit();
        return true;
    }

    public boolean delete(String id) {
        if (!exists(id)) {
            return false;
        }
        file().set(path(id), null);
        commit();
        return true;
    }

    /** Turns an origin off (it is not loaded; players who had it pick another and keep their progress) or on again. */
    public boolean setEnabled(String id, boolean enabled) {
        if (!exists(id)) {
            return false;
        }
        file().set(path(id) + ".enabled", enabled);
        commit();
        return true;
    }

    public boolean isEnabled(String id) {
        return exists(id) && file().raw().getBoolean(path(id) + ".enabled", true);
    }

    public boolean setName(String id, String name) {
        if (!exists(id) || name == null || name.isBlank() || name.length() > 128) {
            return false;
        }
        file().set(path(id) + ".name", name);
        commit();
        return true;
    }

    public boolean setIcon(String id, Material icon) {
        if (!exists(id) || icon == null || !icon.isItem() || icon.isAir()) {
            return false;
        }
        file().set(path(id) + ".icon", icon.name());
        commit();
        return true;
    }

    public boolean setPermission(String id, String permission) {
        if (!exists(id) || permission == null || !permission.matches("[A-Za-z0-9_.\\-]*|none")) {
            return false;
        }
        file().set(path(id) + ".permission", permission.equals("none") ? "" : permission);
        commit();
        return true;
    }

    public boolean setImpact(String id, String impact) {
        if (!exists(id) || impact == null || impact.length() > 64) {
            return false;
        }
        file().set(path(id) + ".impact", impact);
        commit();
        return true;
    }

    public boolean setMaxLevel(String id, int level) {
        if (!exists(id) || level < 1 || level > 10_000) {
            return false;
        }
        file().set(path(id) + ".max-level", level);
        commit();
        return true;
    }

    /** Attribute names written in the file, in order. */
    public List<String> attributes(String id) {
        ConfigurationSection s = file().getSection(path(id) + ".attributes");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    public Object attributeValue(String id, String attribute) {
        return file().raw().get(path(id) + ".attributes." + attribute);
    }

    /** "name value" where value is a number ("4") or a percentage ("10%"). Replaces the attribute's old value. */
    public boolean setAttribute(String id, String text) {
        if (!exists(id) || text == null) {
            return false;
        }
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 2) {
            return false;
        }
        String name = parts[0].toLowerCase(Locale.ROOT).replace('-', '_');
        Object value = parts[1].endsWith("%") ? parts[1] : parse(parts[1]);
        if (value == null) {
            return false;
        }
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        if (OriginCatalog.attribute(name, value, quiet, "editor") == null) {
            return false;
        }
        file().set(path(id) + ".attributes." + name, value);
        commit();
        return true;
    }

    public boolean removeAttribute(String id, String attribute) {
        if (!exists(id) || attributeValue(id, attribute) == null) {
            return false;
        }
        file().set(path(id) + ".attributes." + attribute, null);
        commit();
        return true;
    }

    /** Ability ids written in the file. */
    public List<String> abilities(String id) {
        ConfigurationSection s = file().getSection(path(id) + ".abilities");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    public boolean setAbilityNumber(String id, String ability, String key, int value) {
        if (!exists(id) || !abilities(id).contains(ability) || !(key.equals("cooldown") || key.equals("unlock-level"))
                || value < (key.equals("cooldown") ? 0 : 1) || value > 1_000_000) {
            return false;
        }
        file().set(path(id) + ".abilities." + ability + "." + key, value);
        commit();
        return true;
    }

    private static Double parse(String s) {
        try {
            double v = Double.parseDouble(s);
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
