package dev.nexus.menus;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A customised gui.yml from the single-JAR NexusCore is carried over to NexusMenus' menus.yml. */
class LegacyGuiImportTest {

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void customisedGuiYmlBecomesMenusYml() throws Exception {
        MockBukkit.mock();
        NexusCore core = MockBukkit.load(NexusCore.class);
        File legacy = new File(core.getDataFolder(), "gui.yml");
        Files.writeString(legacy.toPath(), "presets:\n  back:\n    material: SPECTRAL_ARROW\n    name: \"<red>Old back\"\n");

        NexusMenus menus = MockBukkit.load(NexusMenus.class);

        assertTrue(new File(menus.getDataFolder(), "menus.yml").isFile());
        assertEquals("SPECTRAL_ARROW", menus.menusConfig().getString("presets.back.material", ""));
        // Keys the old file did not have are merged in from the defaults.
        assertEquals("BARRIER", menus.menusConfig().getString("presets.close.material", ""));
        assertTrue(legacy.isFile(), "the old file is left in place");
    }

    @Test
    void existingMenusYmlIsNeverReplaced() throws Exception {
        MockBukkit.mock();
        NexusCore core = MockBukkit.load(NexusCore.class);
        Files.writeString(new File(core.getDataFolder(), "gui.yml").toPath(), "presets:\n  back:\n    material: SPECTRAL_ARROW\n");
        File own = new File(core.getDataFolder().getParentFile(),
                core.getDataFolder().getName().replace("NexusCore", "NexusMenus") + "/menus.yml");
        Files.createDirectories(own.getParentFile().toPath());
        Files.writeString(own.toPath(), "presets:\n  back:\n    material: STICK\n");

        NexusMenus menus = MockBukkit.load(NexusMenus.class);

        assertEquals("STICK", menus.menusConfig().getString("presets.back.material", ""));
    }
}
