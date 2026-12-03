package dev.nexus.core;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.config.ConfigMigration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigMigrationTest {

    NexusCore core;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static final List<ConfigMigration> MIGRATIONS = List.of(
            ConfigMigration.rename(1, "teleport-delay", "teleport.delay-seconds"),
            ConfigMigration.rename(2, "old-section", "new-section"),
            new ConfigMigration(3, "price in cents to units", yaml -> {
                if (yaml.isInt("price-cents")) {
                    yaml.set("price", yaml.getInt("price-cents") / 100.0);
                    yaml.set("price-cents", null);
                }
            }));

    @Test
    void oldFileIsMigratedKeepingValuesAndBackedUp() throws Exception {
        File file = new File(core.getDataFolder(), "migrate-test.yml");
        Files.writeString(file.toPath(), """
                # my server's settings
                teleport-delay: 7
                old-section:
                  a: 1
                  b: "two"
                price-cents: 250
                mode: off
                """);
        ConfigFile cfg = core.configs().load(core, "migrate-test.yml", MIGRATIONS);
        assertEquals(7, cfg.getInt("teleport.delay-seconds", 0));
        assertFalse(cfg.raw().contains("teleport-delay"));
        assertEquals(1, cfg.getInt("new-section.a", 0));
        assertEquals("two", cfg.getString("new-section.b", null));
        assertNull(cfg.getSection("old-section"));
        assertEquals(2.5, cfg.getDouble("price", 0));
        assertEquals(3, cfg.getInt(ConfigFile.VERSION_KEY, 0));
        assertEquals("off", cfg.getWord("mode", "on"), "unquoted off is read as the word, not false");
        assertEquals("false", cfg.getString("mode", "on"), "plain getString shows the YAML trap getWord avoids");

        String saved = Files.readString(file.toPath());
        assertTrue(saved.contains("config-version: 3"));
        File[] backups = new File(core.getDataFolder(), "backups/config").listFiles();
        assertNotNull(backups);
        assertEquals(1, backups.length);
        assertTrue(Files.readString(backups[0].toPath()).contains("teleport-delay: 7"), "the old file is kept as it was");

        // Loading again changes nothing and writes no new backup.
        cfg.reload();
        assertEquals(7, cfg.getInt("teleport.delay-seconds", 0));
        assertEquals(1, new File(core.getDataFolder(), "backups/config").listFiles().length);
    }

    @Test
    void renameNeverOverwritesANewValueAlreadySet() throws Exception {
        File file = new File(core.getDataFolder(), "migrate-test2.yml");
        Files.writeString(file.toPath(), """
                teleport-delay: 7
                teleport:
                  delay-seconds: 3
                """);
        ConfigFile cfg = core.configs().load(core, "migrate-test2.yml", MIGRATIONS);
        assertEquals(3, cfg.getInt("teleport.delay-seconds", 0));
        assertFalse(cfg.raw().contains("teleport-delay"));
    }
}
