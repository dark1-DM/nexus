package dev.nexus.homes;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.config.ConfigEditor;
import dev.nexus.menus.config.ConfigSettingsMenu;
import dev.nexus.menus.config.Setting;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Configuration Studio against a real plugin: NexusHomes and its own config.yml. */
class ConfigStudioTest {

    private ServerMock server;
    private NexusCore core;
    private NexusHomes plugin;
    private NexusMenus menus;
    private ConfigEditor editor;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        menus = MockBukkit.load(NexusMenus.class);
        plugin = MockBukkit.load(NexusHomes.class);
        NexusMenus.service().configure(0, "");
        console = (ConsoleCommandSenderMock) server.getConsoleSender();
        editor = menus.configEditor();
        editor.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Setting setting(String key) {
        return editor.find("NexusHomes", key).orElseThrow(() -> new AssertionError("no definition for " + key));
    }

    private Path configFile() {
        return plugin.settingsFile().file().toPath();
    }

    private String fileText() throws IOException {
        return Files.readString(configFile(), StandardCharsets.UTF_8);
    }

    private PlayerMock player(String name, boolean allowed) {
        PlayerMock p = server.addPlayer(name);
        if (allowed) {
            p.addAttachment(menus, ConfigEditor.PERMISSION, true);
        }
        return p;
    }

    @Test
    void homesSettingsAreOfferedWithTheirRealDefaults() {
        assertTrue(editor.plugins().contains("NexusHomes"));
        Setting limit = setting("homes.default-limit");
        assertEquals(plugin.settingsFile().defaults().get("homes.default-limit"), limit.defaultValue());
        assertEquals(3, editor.current(limit));
        assertTrue(editor.isDefault(limit));
    }

    @Test
    void aValidChangeIsWrittenReloadedAndKeepsTheFilesComments() throws Exception {
        String before = fileText();
        assertTrue(before.contains("# Extra home slots"), "the file has comments");
        ConfigEditor.Outcome out = editor.set(console, setting("homes.default-limit"), "7");
        assertEquals(ConfigEditor.Status.CHANGED, out.status(), out.message());
        assertEquals(7, plugin.settingsFile().getInt("homes.default-limit", -1), "the plugin sees the new value");
        assertEquals(7, editor.current(setting("homes.default-limit")));
        String after = fileText();
        assertTrue(after.contains("# Extra home slots"), "comments survive the write");
        assertTrue(after.contains("default-limit: 7"));
        assertEquals(before.replace("default-limit: 3", "default-limit: 7"), after, "only that one line changed");
        assertFalse(editor.isDefault(setting("homes.default-limit")));
    }

    @Test
    void invalidValuesAreRefusedAndTheFileIsUntouched() throws Exception {
        String before = fileText();
        for (String bad : new String[]{"abc", "-1", "5000", "2.5", ""}) {
            ConfigEditor.Outcome out = editor.set(console, setting("homes.default-limit"), bad);
            assertEquals(ConfigEditor.Status.INVALID, out.status(), bad);
        }
        assertEquals(ConfigEditor.Status.INVALID, editor.set(console, setting("menu.click-action"), "fly").status());
        assertEquals(before, fileText());
        assertEquals(3, plugin.settingsFile().getInt("homes.default-limit", -1));
        assertFalse(editor.canUndo("NexusHomes", "config.yml"), "refused changes leave no backup");
    }

    @Test
    void settingTheSameValueChangesNothing() throws Exception {
        String before = fileText();
        assertEquals(ConfigEditor.Status.UNCHANGED, editor.set(console, setting("homes.default-limit"), "3").status());
        assertEquals(before, fileText());
        assertFalse(editor.canUndo("NexusHomes", "config.yml"));
    }

    @Test
    void undoRefusesWhenTheFileWasEditedByHand() throws Exception {
        editor.set(console, setting("homes.default-limit"), "7");
        String edited = fileText() + "# typed by the owner\n";
        Files.writeString(configFile(), edited, StandardCharsets.UTF_8);
        ConfigEditor.Outcome refused = editor.undo(console, "NexusHomes", "config.yml");
        assertEquals(ConfigEditor.Status.FAILED, refused.status());
        assertTrue(refused.message().contains("outside Studio"), refused.message());
        assertEquals(edited, fileText(), "the owner's edit is still there");
        assertTrue(editor.canUndo("NexusHomes", "config.yml"), "the backup is kept");
    }

    @Test
    void aChangeMadeAfterTheHandEditMakesUndoWorkAgain() throws Exception {
        Setting limit = setting("homes.default-limit");
        editor.set(console, limit, "7");
        Files.writeString(configFile(), fileText() + "# typed by the owner\n", StandardCharsets.UTF_8);
        assertEquals(ConfigEditor.Status.FAILED, editor.undo(console, "NexusHomes", "config.yml").status());
        // The next Studio change backs up the file including the owner's edit, so nothing can be lost by undoing it.
        editor.set(console, limit, "9");
        assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusHomes", "config.yml").status());
        assertTrue(fileText().contains("# typed by the owner"), "the hand edit came back with the backup");
        assertEquals(7, plugin.settingsFile().getInt("homes.default-limit", -1));
    }

    @Test
    void redoRefusesWhenTheFileWasEditedByHandAfterAnUndo() throws Exception {
        editor.set(console, setting("homes.default-limit"), "7");
        assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusHomes", "config.yml").status());
        String edited = fileText() + "# typed by the owner\n";
        Files.writeString(configFile(), edited, StandardCharsets.UTF_8);
        assertEquals(ConfigEditor.Status.FAILED, editor.redo(console, "NexusHomes", "config.yml").status());
        assertEquals(edited, fileText());
    }

    @Test
    void historyFromBeforeTheCheckStillUndoes() throws Exception {
        editor.set(console, setting("homes.default-limit"), "7");
        Path dir = menus.getDataFolder().toPath().resolve("config-backups").resolve("NexusHomes");
        try (var list = Files.list(dir)) {
            for (Path marker : list.filter(p -> p.getFileName().toString().endsWith(".written")).toList()) {
                Files.delete(marker);
            }
        }
        Files.writeString(configFile(), fileText() + "# typed by the owner\n", StandardCharsets.UTF_8);
        assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusHomes", "config.yml").status(), "no record to compare with");
    }

    @Test
    void undoAndRedoMoveBetweenVersionsOfTheFile() throws Exception {
        Setting limit = setting("homes.default-limit");
        editor.set(console, limit, "7");
        editor.set(console, limit, "9");
        assertEquals(9, plugin.settingsFile().getInt("homes.default-limit", -1));
        assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusHomes", "config.yml").status());
        assertEquals(7, plugin.settingsFile().getInt("homes.default-limit", -1));
        assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusHomes", "config.yml").status());
        assertEquals(3, plugin.settingsFile().getInt("homes.default-limit", -1));
        assertEquals(ConfigEditor.Status.UNAVAILABLE, editor.undo(console, "NexusHomes", "config.yml").status(), "nothing left to undo");
        assertEquals(ConfigEditor.Status.CHANGED, editor.redo(console, "NexusHomes", "config.yml").status());
        assertEquals(7, plugin.settingsFile().getInt("homes.default-limit", -1));
        editor.set(console, limit, "11");
        assertFalse(editor.canRedo("NexusHomes", "config.yml"), "a new change clears redo");
    }

    @Test
    void resetPutsTheDefaultBack() {
        Setting cost = setting("teleport.cost");
        editor.set(console, cost, "250");
        assertEquals(250.0, ((Number) editor.current(cost)).doubleValue());
        assertEquals(ConfigEditor.Status.CHANGED, editor.reset(console, cost).status());
        assertTrue(editor.isDefault(cost));
        assertEquals(10.0, plugin.settingsFile().getDouble("teleport.cost", -1));
    }

    @Test
    void aFileWithYamlErrorsIsNeverWrittenOver() throws Exception {
        Files.writeString(configFile(), fileText() + "\nbroken: [unclosed\n", StandardCharsets.UTF_8);
        String broken = fileText();
        ConfigEditor.Outcome out = editor.set(console, setting("homes.default-limit"), "7");
        assertEquals(ConfigEditor.Status.FAILED, out.status());
        assertTrue(out.message().contains("YAML errors"), out.message());
        assertEquals(broken, fileText(), "the file was left exactly as it was");
    }

    @Test
    void aKeyMissingFromTheFileIsAddedWithTheSlowerPath() throws Exception {
        String text = fileText().replace("  cost: 10\n", "");
        assertFalse(text.contains("cost: 10"));
        Files.writeString(configFile(), text, StandardCharsets.UTF_8);
        ConfigEditor.Outcome out = editor.set(console, setting("teleport.cost"), "40");
        assertEquals(ConfigEditor.Status.CHANGED, out.status(), out.message());
        assertEquals(40.0, plugin.settingsFile().getDouble("teleport.cost", -1));
        assertEquals(ConfigEditor.Status.CHANGED, editor.undo(console, "NexusHomes", "config.yml").status());
    }

    @Test
    void onlyPeopleWithThePermissionCanChangeSettings() throws Exception {
        PlayerMock nobody = player("Nobody", false);
        String before = fileText();
        assertEquals(ConfigEditor.Status.DENIED, editor.set(nobody, setting("homes.default-limit"), "7").status());
        assertEquals(ConfigEditor.Status.DENIED, editor.reset(nobody, setting("homes.default-limit")).status());
        assertEquals(ConfigEditor.Status.DENIED, editor.undo(nobody, "NexusHomes", "config.yml").status());
        assertEquals(before, fileText());
        PlayerMock admin = player("Admin", true);
        assertEquals(ConfigEditor.Status.CHANGED, editor.set(admin, setting("homes.default-limit"), "7").status());
    }

    @Test
    void onlyTheNewestBackupsAreKept() {
        Setting limit = setting("homes.default-limit");
        for (int i = 1; i <= 25; i++) {
            editor.set(console, limit, String.valueOf(i + 3));
        }
        Path dir = menus.getDataFolder().toPath().resolve("config-backups").resolve("NexusHomes");
        try (var files = Files.list(dir)) {
            assertEquals(20, files.filter(f -> f.getFileName().toString().endsWith(".bak")).count());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void theMenuChangesSwitchesByClickAndNumbersByChat() throws Exception {
        PlayerMock admin = player("Admin", true);
        admin.performCommand("nexus config nexushomes");
        assertInstanceOf(ConfigSettingsMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        click(admin, "Cancel on move", ClickType.LEFT);
        assertFalse(plugin.settingsFile().getBoolean("teleport.cancel-on-move", true));
        click(admin, "Cancel on move", ClickType.RIGHT);
        assertTrue(plugin.settingsFile().getBoolean("teleport.cancel-on-move", false), "right click resets");
        click(admin, "Home limit", ClickType.LEFT);
        assertTrue(core.chatInput().submit(admin, "12"));
        server.getScheduler().performTicks(2);
        assertEquals(12, plugin.settingsFile().getInt("homes.default-limit", -1));
        click(admin, "Home limit", ClickType.LEFT);
        assertTrue(core.chatInput().submit(admin, "99999"));
        server.getScheduler().performTicks(2);
        assertEquals(12, plugin.settingsFile().getInt("homes.default-limit", -1), "an invalid value changes nothing");
        click(admin, "Undo", ClickType.LEFT);
        assertEquals(3, plugin.settingsFile().getInt("homes.default-limit", -1));
    }

    @Test
    void theCommandNeedsThePermission() {
        PlayerMock nobody = player("Nobody", false);
        nobody.performCommand("nexus config");
        assertFalse(nobody.getOpenInventory().getTopInventory() != null
                && nobody.getOpenInventory().getTopInventory().getHolder() instanceof ConfigSettingsMenu);
    }

    private void click(PlayerMock p, String itemName, ClickType type) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getItemMeta() != null && item.getItemMeta().displayName() != null
                    && TextFormatter.plain(item.getItemMeta().displayName()).contains(itemName)) {
                p.simulateInventoryClick(p.getOpenInventory(), type, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + itemName);
    }
}
