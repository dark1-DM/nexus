package dev.nexus.menus.style;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Builds the item presets every Nexus menu uses (filler, border, accents, back, close, page buttons) from the base
 * presets in menus.yml, a named theme from {@code themes:} and an optional season from {@code seasons:}. A theme or
 * season only lists the presets it changes, and only the keys it changes inside them ({@code material}, {@code name}).
 */
public final class MenuTheme {

    private MenuTheme() {
    }

    /**
     * @param base    the {@code presets:} section
     * @param themes  the {@code themes:} section, may be null
     * @param theme   theme name, blank for the base presets
     * @param seasons the {@code seasons:} section, may be null
     * @param season  season name, blank or {@code none} for none
     * @param warn    receives a line for every unknown name or material that was skipped
     * @return a new section; {@code base} is not modified
     */
    public static ConfigurationSection resolve(ConfigurationSection base, ConfigurationSection themes, String theme,
                                               ConfigurationSection seasons, String season, Consumer<String> warn) {
        MemoryConfiguration out = new MemoryConfiguration();
        if (base != null) {
            copy(base, out);
        }
        overlay(out, themes, "theme", theme, warn);
        overlay(out, seasons, "season", season, warn);
        return out;
    }

    private static void overlay(MemoryConfiguration presets, ConfigurationSection source, String kind, String name,
                                Consumer<String> warn) {
        if (name == null || name.isBlank() || name.equalsIgnoreCase("none")) {
            return;
        }
        String key = name.trim().toLowerCase(Locale.ROOT);
        ConfigurationSection chosen = source == null ? null : source.getConfigurationSection(key);
        if (chosen == null) {
            if (!(kind.equals("theme") && key.equals("nexus"))) {
                warn.accept("Unknown " + kind + " '" + name + "' in menus.yml, using the default look.");
            }
            return;
        }
        for (String preset : chosen.getKeys(false)) {
            ConfigurationSection changes = chosen.getConfigurationSection(preset);
            if (changes == null) {
                continue;
            }
            ConfigurationSection target = presets.getConfigurationSection(preset);
            if (target == null) {
                target = presets.createSection(preset);
            }
            for (String field : changes.getKeys(false)) {
                Object value = changes.get(field);
                if (field.equals("material") && !validMaterial(value)) {
                    warn.accept("The " + kind + " '" + name + "' sets '" + value + "' as the material of '" + preset
                            + "', which is not a material; left unchanged.");
                    continue;
                }
                target.set(field, value instanceof ConfigurationSection s ? deep(s) : value);
            }
        }
    }

    private static boolean validMaterial(Object value) {
        return value instanceof String s && Material.matchMaterial(s) != null;
    }

    private static void copy(ConfigurationSection from, ConfigurationSection to) {
        for (String key : from.getKeys(false)) {
            Object value = from.get(key);
            if (value instanceof ConfigurationSection nested) {
                copy(nested, to.createSection(key));
            } else if (value instanceof List<?> list) {
                to.set(key, List.copyOf(list));
            } else {
                to.set(key, value);
            }
        }
    }

    private static ConfigurationSection deep(ConfigurationSection section) {
        MemoryConfiguration copy = new MemoryConfiguration();
        copy(section, copy);
        return copy;
    }
}
