package dev.nexus.rewards;

import dev.nexus.core.NexusCore;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.config.ConfigEditor;
import dev.nexus.menus.config.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Configuration Studio writes to the real config.yml of NexusRewards: every offered setting, one at a time. */
class ConfigStudioWriteTest {

    private NexusRewards plugin;
    private ConfigEditor editor;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    void setUp() {
        var server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        NexusMenus menus = MockBukkit.load(NexusMenus.class);
        plugin = MockBukkit.load(NexusRewards.class);
        NexusMenus.service().configure(0, "");
        console = (ConsoleCommandSenderMock) server.getConsoleSender();
        editor = menus.configEditor();
        editor.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private String fileText() throws IOException {
        return Files.readString(plugin.settingsFile().file().toPath(), StandardCharsets.UTF_8);
    }

    /** A valid text that differs from the current value. */
    private static String other(Setting s, Object current) {
        switch (s.type()) {
            case SWITCH:
                return Boolean.TRUE.equals(current) ? "off" : "on";
            case WHOLE: {
                long now = ((Number) current).longValue();
                long up = now + 1;
                return String.valueOf(s.max() == null || up <= s.max() ? up : now - 1);
            }
            case DECIMAL: {
                double now = ((Number) current).doubleValue();
                double up = now + 1;
                return String.valueOf(s.max() == null || up <= s.max() ? up : now - 1);
            }
            case CHOICE:
                return s.options().stream().filter(o -> !o.equalsIgnoreCase(String.valueOf(current))).findFirst().orElseThrow();
            default:
                return String.valueOf(current).equals("Changed") ? "Changed again" : "Changed";
        }
    }

    @Test
    void everyOfferedSettingCanBeChangedAndPutBack() throws Exception {
        List<Setting> all = editor.settings("NexusRewards");
        assertFalse(all.isEmpty(), "NexusRewards offers settings");
        String original = fileText();
        for (Setting s : all) {
            String before = fileText();
            Object current = editor.current(s);
            String text = other(s, current);
            ConfigEditor.Outcome out = editor.set(console, s, text);
            assertEquals(ConfigEditor.Status.CHANGED, out.status(), s.key() + ": " + out.message());
            Object seen = plugin.settingsFile().raw().get(s.key());
            if (seen instanceof Number n) {
                assertEquals(Double.parseDouble(text), n.doubleValue(), 0.0001, s.key() + " as the plugin sees it");
            } else if (s.type() == Setting.Type.SWITCH) {
                assertEquals(text.equals("on"), seen, s.key() + " as the plugin sees it");
            } else {
                assertEquals(text, String.valueOf(seen), s.key() + " as the plugin sees it");
            }
            long changedLines = 0;
            String[] a = before.split("\\R", -1);
            String[] b = fileText().split("\\R", -1);
            assertEquals(a.length, b.length, s.key() + " keeps the number of lines");
            for (int i = 0; i < a.length; i++) {
                if (!a[i].equals(b[i])) {
                    changedLines++;
                }
            }
            assertEquals(1, changedLines, s.key() + " changes exactly one line");
        }
        for (int i = 0; i < all.size(); i++) {
            assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusRewards", "config.yml").status());
        }
        assertEquals(original, fileText(), "undoing every change gives back the original file");
        assertFalse(editor.canUndo("NexusRewards", "config.yml"));
    }

    @Test
    void invalidValuesLeaveTheFileAlone() throws Exception {
        String before = fileText();
        for (Setting s : editor.settings("NexusRewards")) {
            String bad = switch (s.type()) {
                case SWITCH, WHOLE, DECIMAL -> "not a value";
                case CHOICE -> "no-such-choice";
                case TEXT -> "";
            };
            assertEquals(ConfigEditor.Status.INVALID, editor.set(console, s, bad).status(), s.key());
        }
        assertEquals(before, fileText());
        assertTrue(editor.settings("NexusRewards").size() > 0);
    }
}
