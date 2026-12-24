package dev.nexus.homes;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.config.ConfigEditor;
import dev.nexus.menus.config.ControlCenterMenu;
import dev.nexus.menus.config.Preset;
import dev.nexus.menus.config.PresetPreviewMenu;
import dev.nexus.menus.config.PresetService;
import dev.nexus.menus.config.PresetService.Kind;
import dev.nexus.menus.config.PresetService.Mode;
import dev.nexus.menus.config.PresetsMenu;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Presets and the Control Center against a real plugin. Only NexusHomes runs, so the other plugins' entries count as missing. */
class PresetStudioTest {

    private ServerMock server;
    private NexusHomes plugin;
    private NexusMenus menus;
    private PresetService presets;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        menus = MockBukkit.load(NexusMenus.class);
        plugin = MockBukkit.load(NexusHomes.class);
        NexusMenus.service().configure(0, "");
        console = (ConsoleCommandSenderMock) server.getConsoleSender();
        menus.configEditor().load();
        presets = menus.presets();
        presets.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Preset casual() {
        return presets.find("casual").orElseThrow();
    }

    private int limit() {
        return plugin.settingsFile().getInt("homes.default-limit", -1);
    }

    private String fileText() throws IOException {
        return Files.readString(plugin.settingsFile().file().toPath(), StandardCharsets.UTF_8);
    }

    private PlayerMock admin() {
        PlayerMock p = server.addPlayer("Admin");
        p.addAttachment(menus, ConfigEditor.PERMISSION, true);
        return p;
    }

    private void writePreset(String name, String yaml) throws IOException {
        Path dir = menus.getDataFolder().toPath().resolve("presets");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name + ".yml"), yaml, StandardCharsets.UTF_8);
        presets.load();
    }

    @Test
    void theShippedPresetsAreListedAndTheOtherPluginsAreReportedMissing() {
        assertEquals(java.util.List.of("casual", "standard", "hardcore"), presets.all().stream().map(Preset::id).toList());
        PresetService.Plan plan = presets.plan(casual(), Mode.OVERWRITE);
        assertEquals(4, plan.count(Kind.CHANGE), "the four NexusHomes values differ from the defaults");
        assertEquals(9, plan.count(Kind.MISSING), "Warps and Claims are not installed here");
        assertEquals(0, plan.count(Kind.INVALID));
    }

    @Test
    void aPreviewChangesNothing() throws IOException {
        String before = fileText();
        presets.plan(casual(), Mode.OVERWRITE);
        assertEquals(before, fileText());
        assertEquals(3, limit());
    }

    @Test
    void valuesTheOwnerChangedAreKeptUnlessTheyAskToReplaceThem() {
        menus.configEditor().set(console, menus.configEditor().find("NexusHomes", "homes.default-limit").orElseThrow(), "8");
        PresetService.Plan keep = presets.plan(casual(), Mode.KEEP_CUSTOM);
        assertEquals(3, keep.count(Kind.CHANGE));
        assertEquals(1, keep.count(Kind.KEPT));
        PresetService.Plan all = presets.plan(casual(), Mode.OVERWRITE);
        assertEquals(4, all.count(Kind.CHANGE));
        assertEquals(1, all.customOverwritten());
        presets.apply(console, keep);
        assertEquals(8, limit(), "the owner's value survived");
        assertFalse(plugin.settingsFile().getBoolean("teleport.cancel-on-move", true), "the others changed");
    }

    @Test
    void applyingWritesThroughTheEditorAndRollbackPutsEverythingBack() throws IOException {
        String original = fileText();
        PresetService.Result result = presets.apply(console, presets.plan(casual(), Mode.OVERWRITE));
        assertEquals(4, result.changed());
        assertEquals(0, result.failed());
        assertEquals(5, limit());
        assertEquals(0, plugin.settingsFile().getInt("teleport.cost", -1));
        assertTrue(fileText().contains("# Extra home slots"), "comments survive");
        assertEquals("Casual", presets.lastApplied().orElseThrow());

        PresetService.Result back = presets.rollback(console);
        assertEquals(4, back.changed());
        assertEquals(3, limit());
        assertEquals(10, plugin.settingsFile().getInt("teleport.cost", -1));
        assertTrue(presets.lastApplied().isEmpty());
        assertEquals(original.replace("\r\n", "\n"), fileText().replace("\r\n", "\n"), "the file reads as it did before");
        assertEquals(0, presets.rollback(console).changed(), "a second rollback has nothing to do");
    }

    @Test
    void rollbackBringsBackTheOwnersOwnValues() {
        menus.configEditor().set(console, menus.configEditor().find("NexusHomes", "homes.default-limit").orElseThrow(), "8");
        presets.apply(console, presets.plan(casual(), Mode.OVERWRITE));
        assertEquals(5, limit());
        presets.rollback(console);
        assertEquals(8, limit());
    }

    @Test
    void rollbackRestoresWhatTheEditorReplacedNotWhatThePlanSaw() {
        PresetService.Plan plan = presets.plan(casual(), Mode.OVERWRITE);
        // The owner edits the value after the preview was made and before it is confirmed.
        menus.configEditor().set(console, menus.configEditor().find("NexusHomes", "homes.default-limit").orElseThrow(), "8");
        presets.apply(console, plan);
        assertEquals(5, limit());
        presets.rollback(console);
        assertEquals(8, limit(), "the owner's later value comes back, not the one from the preview");
    }

    @Test
    void aPresetReloadsEachPluginOnceNoMatterHowManyValuesItChanges() {
        java.util.concurrent.atomic.AtomicInteger reloads = new java.util.concurrent.atomic.AtomicInteger();
        menus.nexus().modules().register(plugin, "reload-counter", reloads::incrementAndGet);
        PresetService.Result applied = presets.apply(console, presets.plan(casual(), Mode.OVERWRITE));
        assertEquals(4, applied.changed());
        assertEquals(1, reloads.get(), "four values, one reload");
        reloads.set(0);
        assertEquals(4, presets.rollback(console).changed());
        assertEquals(1, reloads.get(), "a rollback reloads once too");
        reloads.set(0);
        menus.configEditor().set(console, menus.configEditor().find("NexusHomes", "homes.default-limit").orElseThrow(), "9");
        assertEquals(1, reloads.get(), "a single change still reloads");
    }

    @Test
    void entriesThatAreNotAllowedOrNotListedAreSkippedAndTheRestStillWorks() throws IOException {
        writePreset("trial", """
                name: "Trial"
                description: "test"
                settings:
                  - { plugin: NexusHomes, key: homes.default-limit, value: 5000 }
                  - { plugin: NexusHomes, key: homes.default-name, value: "x" }
                  - { plugin: NexusHomes, key: teleport.cooldown-seconds, value: 9 }
                """);
        Preset trial = presets.find("trial").orElseThrow();
        assertTrue(trial.custom());
        PresetService.Plan plan = presets.plan(trial, Mode.OVERWRITE);
        assertEquals(1, plan.count(Kind.INVALID), "5000 is above the allowed range");
        assertEquals(1, plan.count(Kind.MISSING), "default-name has no definition");
        assertEquals(1, plan.count(Kind.CHANGE));
        presets.apply(console, plan);
        assertEquals(3, limit());
        assertEquals(9, plugin.settingsFile().getInt("teleport.cooldown-seconds", -1));
    }

    @Test
    void brokenPresetFilesAreIgnored() throws IOException {
        writePreset("empty", "name: \"Empty\"\nsettings: []\n");
        writePreset("noname", "settings:\n  - { plugin: NexusHomes, key: homes.default-limit, value: 4 }\n");
        writePreset("Bad Name", "name: \"x\"\nsettings:\n  - { plugin: NexusHomes, key: homes.default-limit, value: 4 }\n");
        writePreset("broken", "name: [unclosed\n");
        assertEquals(3, presets.all().size(), "only the shipped presets are left");
    }

    @Test
    void anOwnerPresetWithTheSameNameReplacesTheShippedOne() throws IOException {
        writePreset("casual", "name: \"My casual\"\ndescription: \"mine\"\nsettings:\n  - { plugin: NexusHomes, key: homes.default-limit, value: 9 }\n");
        assertEquals("My casual", casual().name());
        assertTrue(casual().custom());
        assertEquals(3, presets.all().size());
    }

    @Test
    void withoutThePermissionNothingIsAppliedOrRolledBack() throws IOException {
        PlayerMock nobody = server.addPlayer("Nobody");
        String before = fileText();
        PresetService.Result result = presets.apply(nobody, presets.plan(casual(), Mode.OVERWRITE));
        assertEquals(0, result.changed());
        assertNotNull(result.firstError());
        assertEquals(before, fileText());
        presets.apply(console, presets.plan(casual(), Mode.OVERWRITE));
        assertEquals(0, presets.rollback(nobody).changed());
        assertEquals(5, limit());
    }

    @Test
    void theHistoryIsKeptOnDiskWithoutAnythingButSettingNames() throws IOException {
        presets.apply(console, presets.plan(casual(), Mode.OVERWRITE));
        Path history = menus.getDataFolder().toPath().resolve("preset-history.yml");
        String text = Files.readString(history, StandardCharsets.UTF_8);
        assertTrue(text.contains("homes.default-limit"));
        assertTrue(text.contains("preset: casual"));
    }

    @Test
    void theControlCenterAppliesAPresetAfterAPreviewAndConfirmation() {
        PlayerMock admin = admin();
        admin.performCommand("nexus control");
        assertInstanceOf(ControlCenterMenu.class, openMenu(admin));
        click(admin, "Presets");
        assertInstanceOf(PresetsMenu.class, openMenu(admin));
        click(admin, "Casual");
        assertInstanceOf(PresetPreviewMenu.class, openMenu(admin));
        assertEquals(3, limit(), "a preview does not change anything");
        click(admin, "Apply, keep my values");
        assertEquals(3, limit(), "nothing happens before the confirmation");
        click(admin, "Confirm");
        assertEquals(5, limit());

        admin.performCommand("nexus control");
        click(admin, "Roll back last preset");
        assertEquals(5, limit(), "rolling back asks first as well");
        click(admin, "Confirm");
        assertEquals(3, limit());
    }

    @Test
    void replacingTheOwnersValuesNeedsItsOwnButtonAndAConfirmation() {
        menus.configEditor().set(console, menus.configEditor().find("NexusHomes", "homes.default-limit").orElseThrow(), "8");
        PlayerMock admin = admin();
        admin.performCommand("nexus control");
        click(admin, "Presets");
        click(admin, "Casual");
        click(admin, "Apply and replace my values");
        assertEquals(8, limit());
        click(admin, "Confirm");
        assertEquals(5, limit());
    }

    @Test
    void thereIsNothingToRollBackAtFirst() {
        PlayerMock admin = admin();
        admin.performCommand("nexus control");
        assertTrue(hasItem(admin, "Nothing to roll back"));
    }

    @Test
    void theControlCenterNeedsThePermission() {
        PlayerMock nobody = server.addPlayer("Nobody");
        nobody.performCommand("nexus control");
        assertFalse(openMenu(nobody) instanceof ControlCenterMenu);
    }

    private Object openMenu(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv == null ? null : inv.getHolder();
    }

    private boolean hasItem(PlayerMock p, String name) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getItemMeta() != null && item.getItemMeta().displayName() != null
                    && TextFormatter.plain(item.getItemMeta().displayName()).contains(name)) {
                return true;
            }
        }
        return false;
    }

    private void click(PlayerMock p, String itemName) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getItemMeta() != null && item.getItemMeta().displayName() != null
                    && TextFormatter.plain(item.getItemMeta().displayName()).contains(itemName)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + itemName);
    }
}
