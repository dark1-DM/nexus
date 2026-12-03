package dev.nexus.core;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.config.ConfigValidator;
import dev.nexus.core.config.ConfigValidator.Issue;
import dev.nexus.core.config.ConfigValidator.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigValidatorTest {

    ServerMock server;
    NexusCore core;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void bundledConfigsHaveNoProblems() {
        List<Issue> issues = ConfigValidator.validate(core.configs().all());
        assertEquals(List.of(), issues);
    }

    @Test
    void typosWrongTypesAndBadMaterialsAreReported() throws Exception {
        ConfigFile cfg = core.coreConfig();
        String text = Files.readString(cfg.file().toPath())
                .replace("debug: false", "debug: maybe")
                .replace("  autosave-interval-seconds: 300", "  autosave-interval-seconds: 300\n  autosave-intervall-seconds: 60")
                .replace("  keep: 10", "  keep: ten");
        Files.writeString(cfg.file().toPath(), text);
        cfg.reload();

        List<Issue> issues = ConfigValidator.validate(cfg);
        assertTrue(issues.stream().anyMatch(i -> i.level() == Level.ERROR && i.path().equals("debug")
                && i.message().contains("true or false")), issues.toString());
        assertTrue(issues.stream().anyMatch(i -> i.level() == Level.ERROR && i.path().equals("backups.keep")
                && i.message().contains("number")), issues.toString());
        assertTrue(issues.stream().anyMatch(i -> i.level() == Level.WARNING
                && i.path().equals("player-data.autosave-intervall-seconds")
                && i.message().contains("did you mean 'player-data.autosave-interval-seconds'")), issues.toString());

        File menu = new File(core.getDataFolder(), "validate-content.yml");
        Files.writeString(menu.toPath(), """
                items:
                  a:
                    material: DIAMOND_SWORDD
                    sound: "entity.not_a_real.sound"
                  b:
                    material: "{material}"
                    sound: click
                  c:
                    material: stone
                    sound: "ui.button.click|0.5|1"
                """);
        ConfigFile content = core.configs().loadContent(core, "validate-content.yml");
        List<Issue> found = ConfigValidator.validate(content);
        assertTrue(found.stream().anyMatch(i -> i.path().equals("items.a.material") && i.level() == Level.ERROR), found.toString());
        assertTrue(found.stream().noneMatch(i -> i.path().startsWith("items.b") || i.path().startsWith("items.c")), found.toString());
    }

    @Test
    void entriesUsersAddAreNotCalledTypos() throws Exception {
        File file = new File(core.getDataFolder(), "validate-settings.yml");
        Files.writeString(file.toPath(), """
                limits:
                  default: 4
                  defualt: 5
                  max: 10
                ranks:
                  vip:
                    homes: 5
                  mvp:
                    homes: 9
                world-limits:
                  world_nether: 2
                """);
        ConfigFile cfg = core.configs().load(core, "validate-settings.yml");
        List<Issue> issues = ConfigValidator.validate(cfg);
        assertEquals(1, issues.size(), issues.toString());
        assertEquals("limits.defualt", issues.getFirst().path());
        assertTrue(issues.getFirst().message().contains("did you mean 'limits.default'"));
    }
}
