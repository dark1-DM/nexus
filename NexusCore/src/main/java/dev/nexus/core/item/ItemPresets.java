package dev.nexus.core.item;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.Locale;

/**
 * Named item presets ({@code preset: back}) that YAML item definitions can start from. NexusMenus fills this from
 * its menus.yml theme; without NexusMenus the preset list is empty and items are used as written.
 */
public final class ItemPresets {

    private static volatile ConfigurationSection presets = new MemoryConfiguration();

    private ItemPresets() {
    }

    public static void set(ConfigurationSection section) {
        presets = section != null ? section : new MemoryConfiguration();
    }

    /** A preset item definition such as {@code back}, {@code close} or {@code filler}; null if unknown. */
    public static ConfigurationSection get(String name) {
        return name == null ? null : presets.getConfigurationSection(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Returns the effective item definition: if {@code section} names a {@code preset}, the preset's keys are used
     * as defaults and the section's own keys override them.
     */
    public static ConfigurationSection resolve(ConfigurationSection section) {
        if (section == null || !section.isString("preset")) {
            return section;
        }
        ConfigurationSection preset = get(section.getString("preset"));
        if (preset == null) {
            return section;
        }
        MemoryConfiguration merged = new MemoryConfiguration();
        for (String key : preset.getKeys(true)) {
            if (!preset.isConfigurationSection(key)) {
                merged.set(key, preset.get(key));
            }
        }
        for (String key : section.getKeys(true)) {
            if (!section.isConfigurationSection(key) && !key.equals("preset")) {
                merged.set(key, section.get(key));
            }
        }
        return merged;
    }
}
