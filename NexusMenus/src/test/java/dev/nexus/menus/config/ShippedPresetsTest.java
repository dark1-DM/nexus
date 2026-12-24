package dev.nexus.menus.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The presets that ship with NexusMenus have to match the shipped setting definitions and the plugins' real config files. */
class ShippedPresetsTest {

    private static final File PRESETS = new File("src/main/resources/presets");

    private static Map<String, Setting> definitions() {
        Map<String, Setting> out = new HashMap<>();
        File[] files = new File("src/main/resources/settings").listFiles((d, n) -> n.endsWith(".yml"));
        assertNotNull(files);
        for (File f : files) {
            String plugin = f.getName().replace(".yml", "");
            YamlConfiguration source = YamlConfiguration.loadConfiguration(f);
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                    new File("../" + plugin + "/src/main/resources/" + source.getString("file", "config.yml")));
            for (Setting s : SettingDefinitions.parse(plugin, source, defaults, Logger.getLogger("presets-test"))) {
                out.put(plugin + ":" + s.key(), s);
            }
        }
        return out;
    }

    private static List<String> ids() {
        return YamlConfiguration.loadConfiguration(new File(PRESETS, "index.yml")).getStringList("presets");
    }

    @Test
    void everyListedPresetExistsAndHasANameAndDescription() {
        assertEquals(3, ids().size());
        for (String id : ids()) {
            File f = new File(PRESETS, id + ".yml");
            assertTrue(f.isFile(), id);
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            assertTrue(!y.getString("name", "").isBlank(), id + " name");
            assertTrue(!y.getString("description", "").isBlank(), id + " description");
        }
    }

    @Test
    void everyEntryNamesADefinedSettingAndHasAnAllowedValue() {
        Map<String, Setting> defs = definitions();
        for (String id : ids()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(PRESETS, id + ".yml"));
            List<Map<?, ?>> entries = y.getMapList("settings");
            assertTrue(!entries.isEmpty(), id);
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Map<?, ?> e : entries) {
                String key = e.get("plugin") + ":" + e.get("key");
                Setting s = defs.get(key);
                assertNotNull(s, id + " uses an undefined setting " + key);
                assertTrue(seen.add(key), id + " lists " + key + " twice");
                SettingParser.Parsed parsed = SettingParser.parse(s, String.valueOf(e.get("value")));
                assertTrue(parsed.ok(), id + " " + key + ": " + parsed.error());
            }
        }
    }

    @Test
    void standardIsExactlyWhatTheSettingsDefaultTo() {
        Map<String, Setting> defs = definitions();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(PRESETS, "standard.yml"));
        for (Map<?, ?> e : y.getMapList("settings")) {
            Setting s = defs.get(e.get("plugin") + ":" + e.get("key"));
            SettingParser.Parsed parsed = SettingParser.parse(s, String.valueOf(e.get("value")));
            assertTrue(ConfigEditor.same(s.defaultValue(), parsed.value()), s.key() + " is " + parsed.value() + ", default " + s.defaultValue());
        }
    }
}
