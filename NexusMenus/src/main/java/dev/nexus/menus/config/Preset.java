package dev.nexus.menus.config;

import java.util.List;

/**
 * A named set of setting values, for example "Casual". Entries refer to settings that Configuration Studio knows,
 * so every value is checked against the setting's own type and range before it is used.
 */
public record Preset(String id, String name, String description, List<Entry> entries, boolean custom) {

    /** One value for one setting. {@code value} is the raw YAML value. */
    public record Entry(String plugin, String key, Object value) {
    }

    public Preset {
        entries = List.copyOf(entries);
    }
}
