package dev.nexus.core.config;

import org.bukkit.configuration.file.YamlConfiguration;

import java.util.function.Consumer;

/**
 * One versioned change to a configuration file, for settings that were renamed, moved or changed format.
 * <p>
 * A file's {@code config-version} key says which migrations it already has. On load, every migration with a higher
 * version runs in order on the user's file, then the key is updated and the file saved (after a copy of the old file
 * is kept in {@code plugins/<Plugin>/backups/config/}). Files without the key count as version 0. A migration must
 * keep the user's values: move them, never reset them.
 *
 * @param version     1, 2, 3... matching {@code config-version} in the bundled file
 * @param description shown in the console when it runs
 * @param action      changes the user's file in place
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public record ConfigMigration(int version, String description, Consumer<YamlConfiguration> action) {

    /** Moves the value at {@code from} to {@code to} unless {@code to} is already set. Sections move whole. */
    public static ConfigMigration rename(int version, String from, String to) {
        return new ConfigMigration(version, from + " -> " + to, yaml -> move(yaml, from, to));
    }

    static void move(YamlConfiguration yaml, String from, String to) {
        if (!yaml.contains(from, true)) {
            return;
        }
        Object value = yaml.isConfigurationSection(from) ? yaml.getConfigurationSection(from).getValues(true) : yaml.get(from);
        if (!yaml.contains(to, true)) {
            if (yaml.isConfigurationSection(from)) {
                yaml.createSection(to, yaml.getConfigurationSection(from).getValues(false));
            } else {
                yaml.set(to, value);
            }
            java.util.List<String> comments = yaml.getComments(from);
            if (!comments.isEmpty()) {
                yaml.setComments(to, comments);
            }
        }
        yaml.set(from, null);
    }
}
