package dev.nexus.menus.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingDefinitionsTest {

    private static final Logger LOG = Logger.getLogger("settings-test");

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(text);
        return y;
    }

    private static List<String> warnings(Runnable run) {
        List<String> seen = new java.util.ArrayList<>();
        Handler h = new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    seen.add(r.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        LOG.addHandler(h);
        try {
            run.run();
        } finally {
            LOG.removeHandler(h);
        }
        return seen;
    }

    private static final String DEFAULTS = """
            limit: 3
            enabled: true
            mode: fast
            nested:
              price: 2.5
            """;

    @Test
    void validDefinitionsAreParsedAndSortedByCategory() throws Exception {
        YamlConfiguration source = yaml("""
                settings:
                  - key: nested.price
                    name: Price
                    category: Money
                    type: decimal
                    min: 0
                    description: What it costs.
                  - key: limit
                    name: Limit
                    category: Limits
                    type: whole
                    min: 0
                    max: 10
                    description: How many.
                    apply: live
                """);
        List<Setting> out = SettingDefinitions.parse("NexusDemo", source, yaml(DEFAULTS), LOG);
        assertEquals(2, out.size());
        assertEquals("limit", out.get(0).key(), "Limits sorts before Money");
        assertEquals(3, out.get(0).defaultValue());
        assertEquals(Setting.Apply.LIVE, out.get(0).apply());
        assertEquals(Setting.Apply.RELOAD, out.get(1).apply(), "reload is the default");
    }

    @Test
    void definitionsThatDoNotMatchTheConfigAreSkippedWithAWarning() throws Exception {
        YamlConfiguration source = yaml("""
                settings:
                  - {key: missing.key, name: Gone, type: whole, description: x}
                  - {key: enabled, name: Wrong type, type: whole, description: x}
                  - {key: limit, name: Out of range, type: whole, min: 5, max: 10, description: x}
                  - {key: mode, name: Bad choice, type: choice, options: [slow, normal], description: x}
                  - {key: nested.price, name: No description, type: decimal}
                  - {key: password, name: Secret, type: text, description: x}
                  - {key: nested, name: A section, type: text, description: x}
                  - {key: limit2, name: Unknown type, type: tree, description: x}
                  - {name: No key, type: text, description: x}
                  - {key: limit, name: Twice, type: whole, description: x}
                  - {key: limit, name: Twice again, type: whole, description: x}
                """);
        YamlConfiguration defaults = yaml(DEFAULTS + "password: abc\n");
        List<Setting>[] out = new List[1];
        List<String> warnings = warnings(() -> out[0] = SettingDefinitions.parse("NexusDemo", source, defaults, LOG));
        assertEquals(1, out[0].size(), "only the first valid copy of a repeated key is kept");
        assertEquals("Twice", out[0].get(0).name());
        assertEquals(10, warnings.size(), warnings.toString());
    }

    @Test
    void keysThatLookLikeCredentialsAreNeverEditable() throws Exception {
        YamlConfiguration source = yaml("""
                settings:
                  - {key: database.password, name: Password, type: text, description: The database password.}
                  - {key: discord.bot-token, name: Token, type: text, description: The bot token.}
                  - {key: api-key, name: Key, type: text, description: A key.}
                """);
        YamlConfiguration defaults = yaml("database:\n  password: x\ndiscord:\n  bot-token: y\napi-key: z\n");
        assertTrue(SettingDefinitions.parse("NexusDemo", source, defaults, LOG).isEmpty());
    }

    @Test
    void everyBundledDefinitionMatchesTheRealConfigFile() throws IOException {
        File settingsDir = new File("src/main/resources/settings");
        File[] files = settingsDir.listFiles((d, n) -> n.endsWith(".yml"));
        assertTrue(files != null && files.length >= 4, "bundled definitions are present");
        for (File f : files) {
            String plugin = f.getName().replace(".yml", "");
            YamlConfiguration source = YamlConfiguration.loadConfiguration(f);
            File config = new File("../" + plugin + "/src/main/resources/" + source.getString("file", "config.yml"));
            assertTrue(config.isFile(), "config file of " + plugin + " not found at " + config);
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(config);
            List<String> warnings = warnings(() -> {
                List<Setting> parsed = SettingDefinitions.parse(plugin, source, defaults, LOG);
                assertEquals(source.getMapList("settings").size(), parsed.size(), plugin + " definitions");
                assertFalse(parsed.isEmpty());
            });
            assertTrue(warnings.isEmpty(), plugin + ": " + warnings);
        }
    }
}
