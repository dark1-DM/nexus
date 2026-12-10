package dev.nexus.pluginmanager.integration;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Loads the plugin inventory from {@code known-plugins.yml}. */
public final class KnownPlugins {

    private KnownPlugins() {
    }

    public static List<KnownPlugin> load(InputStream stream) {
        List<KnownPlugin> out = new ArrayList<>();
        if (stream == null) {
            return out;
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(reader);
            ConfigurationSection plugins = yaml.getConfigurationSection("plugins");
            if (plugins == null) {
                return out;
            }
            for (String id : plugins.getKeys(false)) {
                ConfigurationSection s = plugins.getConfigurationSection(id);
                if (s == null) {
                    continue;
                }
                out.add(new KnownPlugin(id, s.getStringList("names"), s.getStringList("name-prefixes"),
                        s.getBoolean("name-verified", false), s.getString("nexus-name", "")));
            }
        } catch (java.io.IOException | RuntimeException e) {
            return out;
        }
        return out;
    }
}
