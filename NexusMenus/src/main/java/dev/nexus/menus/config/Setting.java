package dev.nexus.menus.config;

import java.util.List;

/**
 * One setting of a plugin that Configuration Studio can edit.
 *
 * @param plugin       owner plugin name, e.g. {@code NexusHomes}
 * @param file         file inside the plugin's folder, {@code config.yml}
 * @param key          YAML path of the value
 * @param name         short name shown in the menu
 * @param category     group shown in the menu
 * @param description  what the setting does, plain text
 * @param effect       what changes in the game when it is changed, plain text
 * @param example      a sensible value, shown as text
 * @param type         kind of value
 * @param min          lowest allowed number, or null
 * @param max          highest allowed number, or null
 * @param options      allowed values of an {@link Type#CHOICE}
 * @param maxLength    longest allowed {@link Type#TEXT}
 * @param apply        when a change takes effect
 * @param defaultValue the plugin's own default for this key
 */
public record Setting(String plugin, String file, String key, String name, String category, String description, String effect,
                      String example, Type type, Double min, Double max, List<String> options, int maxLength, Apply apply,
                      Object defaultValue) {

    /** Kind of value. */
    public enum Type { SWITCH, WHOLE, DECIMAL, TEXT, CHOICE }

    /** When a changed value is used by the plugin. */
    public enum Apply {
        /** Read every time it is needed: nothing more to do. */
        LIVE,
        /** The plugin is reloaded after the change. */
        RELOAD,
        /** Only a server restart makes the plugin use it. */
        RESTART
    }

    public Setting {
        options = List.copyOf(options);
    }

    /** A readable range, for example {@code 0 to 100}, {@code at least 1} or {@code any}. */
    public String rangeText() {
        return switch (type) {
            case SWITCH -> "on or off";
            case CHOICE -> String.join(", ", options);
            case TEXT -> "up to " + maxLength + " characters";
            case WHOLE, DECIMAL -> {
                String lo = min == null ? null : format(min);
                String hi = max == null ? null : format(max);
                yield lo != null && hi != null ? lo + " to " + hi : lo != null ? "at least " + lo : hi != null ? "at most " + hi : "any number";
            }
        };
    }

    private String format(double v) {
        return type == Type.WHOLE ? String.valueOf((long) v) : String.valueOf(v);
    }
}
