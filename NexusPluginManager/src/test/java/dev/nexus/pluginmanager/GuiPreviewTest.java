package dev.nexus.pluginmanager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.nexus.core.NexusCore;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.pluginmanager.config.BackupInfo;
import dev.nexus.pluginmanager.config.ConfigScanner;
import dev.nexus.pluginmanager.gui.*;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.Finding;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.KnownPlugin;
import dev.nexus.pluginmanager.integration.SupportLevel;
import dev.nexus.pluginmanager.updates.UpdateResult;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/**
 * Writes the menus as JSON for the preview renderer (tools: mcrender.py). Runs only with -Dpm.preview.dir=DIR. The
 * server is a mock server with sample plugins, so the previews show the real menu code with sample data.
 */
@EnabledIfSystemProperty(named = "pm.preview.dir", matches = ".+")
class GuiPreviewTest {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static Object json(Component c) {
        return GSON.fromJson(GsonComponentSerializer.gson().serializer().toJson(GsonComponentSerializer.gson().serializeToTree(c)), Object.class);
    }

    private static void dump(Menu menu, org.bukkit.entity.Player p, String id, String label, String how) throws Exception {
        menu.open(p);
        Inventory inv = menu.getInventory();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plugin", "pluginmanager");
        out.put("id", id);
        out.put("label", label);
        out.put("how", how);
        out.put("menuClass", menu.getClass().getSimpleName());
        out.put("rows", menu.rows());
        out.put("title", json(menu.title()));
        List<Map<String, Object>> slots = new ArrayList<>();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType().isAir()) {
                continue;
            }
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("slot", i);
            s.put("material", it.getType().getKey().getKey());
            s.put("amount", it.getAmount());
            ItemMeta meta = it.getItemMeta();
            if (meta != null) {
                if (meta.displayName() != null) {
                    s.put("name", json(meta.displayName()));
                }
                if (meta.lore() != null) {
                    List<Object> lore = new ArrayList<>();
                    for (Component c : meta.lore()) {
                        lore.add(json(c));
                    }
                    s.put("lore", lore);
                }
                s.put("glint", meta.hasEnchants());
                try {
                    s.put("hideTooltip", meta.isHideTooltip());
                } catch (Throwable ignored) {
                    // not available
                }
            }
            slots.add(s);
        }
        out.put("slots", slots);
        Path dir = Path.of(System.getProperty("pm.preview.dir"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pluginmanager__" + id + ".json"), GSON.toJson(out), StandardCharsets.UTF_8);
    }

    private static PluginInfo info(String name, String version, boolean enabled, boolean nexus, int order, List<String> hard, List<String> soft) {
        return new PluginInfo(name, version, enabled, nexus, (nexus ? "dev.nexus." : "org.sample.") + name.toLowerCase(), "26.1",
                "Sample plugin used for this preview.", "", List.of("Sample Author"), hard, soft, List.of(), List.of(),
                List.of(name.toLowerCase(), name.toLowerCase().substring(0, 2)), List.of(name.toLowerCase() + ".use", name.toLowerCase() + ".admin"), order);
    }

    @Test
    void writePreviews() throws Exception {
        ServerMock server = MockBukkit.mock();
        try {
            server.addSimpleWorld("world");
            MockBukkit.load(NexusCore.class);
            MockBukkit.load(dev.nexus.menus.NexusMenus.class);
            NexusPluginManager pm = MockBukkit.load(NexusPluginManager.class);
            PmGui gui = pm.gui();
            var admin = server.addPlayer("Admin");
            admin.setOp(true);

            List<PluginInfo> plugins = new ArrayList<>();
            String[] nexus = {"NexusCore", "NexusMenus", "NexusHomes", "NexusWarps", "NexusEconomy", "NexusShop", "NexusClaims", "NexusPluginManager"};
            String[] third = {"LuckPerms", "Vault", "PlaceholderAPI", "EssentialsX", "WorldGuard", "WorldEdit", "Multiverse-Core", "Geyser-Spigot",
                    "floodgate", "ViaVersion", "CoreProtect", "BlueMap", "GrimAC", "ExcellentCrates", "Quests", "OldPlugin"};
            int order = 0;
            for (String n : nexus) {
                plugins.add(info(n, "2.0.0", true, true, order++, n.equals("NexusCore") ? List.of() : List.of("NexusCore"), List.of("Vault")));
            }
            for (String n : third) {
                plugins.add(info(n, "5.5." + order, !n.equals("OldPlugin"), false, order++,
                        n.equals("WorldGuard") ? List.of("WorldEdit") : n.equals("ExcellentCrates") ? List.of("nightcore") : List.of(), List.of()));
            }
            List<DependencyIssue> issues = List.of(
                    new DependencyIssue(DependencyIssue.Type.MISSING_REQUIRED, "ExcellentCrates", "nightcore", "ExcellentCrates needs nightcore, which is not installed"),
                    new DependencyIssue(DependencyIssue.Type.PLUGIN_DISABLED, "OldPlugin", "", "OldPlugin is installed but disabled"),
                    new DependencyIssue(DependencyIssue.Type.SOFT_MISSING, "NexusShop", "Vault", "NexusShop can use Vault, which is not installed"));
            List<IntegrationStatus> statuses = new ArrayList<>();
            statuses.add(status("LuckPerms", "LuckPerms 5.5.71", SupportLevel.FULLY_TESTED, List.of(ok("meta"), ok("groups"), ok("server name"), ok("api version")), "tested on 5.5.71", "active"));
            statuses.add(status("Vault", "Vault 1.7.3", SupportLevel.CONNECTED, List.of(ok("economy provider"), ok("balance"), ok("deposit"), ok("withdraw"), ok("permission provider")), "", "active"));
            statuses.add(status("PlaceholderAPI", "PlaceholderAPI 2.12.3", SupportLevel.PARTIAL,
                    List.of(ok("expansion registered"), new Check("%nexus_core_modules%", false, "returned the placeholder text unchanged"), ok("api")), "", "active"));
            statuses.add(status("EssentialsX", "Essentials 2.22.0", SupportLevel.DETECTED, List.of(), "", "off"));
            statuses.add(status("WorldGuard", "WorldGuard 7.0.21", SupportLevel.DETECTED, List.of(), "", ""));
            statuses.add(status("Geyser", "", SupportLevel.NOT_INSTALLED, List.of(), "", ""));
            GuiData data = new GuiData(new ServerSnapshot(plugins, List.of(), List.of(), Instant.now()), issues, statuses,
                    List.of(new Finding(Finding.Type.COMMAND_SHADOWED, List.of("Essentials", "NexusHomes"), "/home is listed by NexusHomes but answered by Essentials",
                            "Use NexusCore's command take-over (commands.take-over) for this label.")), System.currentTimeMillis());

            dump(new MainMenu(gui, data), admin, "main", "Dashboard", "/pm");
            dump(new PluginsMenu(gui, data), admin, "plugins", "Installed plugins", "/pm gui plugins");
            PluginsMenu searched = new PluginsMenu(gui, data);
            searched.search("nexus");
            dump(searched, admin, "plugins-search", "Installed plugins, searched for \"nexus\"", "search button");
            dump(new PluginInfoMenu(gui, data, plugins.stream().filter(p -> p.name().equals("ExcellentCrates")).findFirst().orElseThrow()),
                    admin, "plugin", "Plugin page with a missing dependency", "click a plugin");
            dump(new IntegrationsMenu(gui, data), admin, "integrations", "Integration manager", "/pm gui integrations");
            IntegrationsMenu im = new IntegrationsMenu(gui, data);
            im.open(admin);
            im.performClick(admin, 10 + 2);
            dump(new DependenciesMenu(gui, data, null), admin, "dependencies", "Dependency overview", "/pm gui dependencies");

            pm.errors().collector().record("ERROR", "Shop", "[Shop] Could not save the shop file", new java.io.IOException("Disk full"));
            pm.errors().collector().record("WARN", "ExcellentCrates", "[ExcellentCrates] Missing economy hook", null);
            dump(new ErrorsMenu(gui, null), admin, "errors", "Error monitoring", "/pm gui errors");
            dump(new PerformanceMenu(gui), admin, "performance", "Performance dashboard", "/pm gui performance");

            Path folder = Files.createTempDirectory("pmpreview");
            Files.writeString(folder.resolve("config.yml"), "x: 1\n");
            Files.writeString(folder.resolve("messages.yml"), "y: 2\n");
            Files.createDirectories(folder.resolve("data"));
            Files.writeString(folder.resolve("data").resolve("kits.yml"), "k: 3\n");
            dump(new ConfigPluginsMenu(gui, data), admin, "configs", "Configuration manager: choose a plugin", "/pm gui configs");
            dump(new ConfigFilesMenu(gui, "NexusShop", folder, ConfigScanner.scan(folder, 100, 2048 * 1024L)), admin, "config-files",
                    "Configuration files of one plugin (contents never shown)", "click a plugin");
            BackupInfo b1 = new BackupInfo("shop-20261205-1801", "NexusShop", "2.0.0", System.currentTimeMillis() - 3_600_000, "before price change", 3, 4096);
            BackupInfo b2 = new BackupInfo("homes-20261204-0912", "NexusHomes", "2.0.0", System.currentTimeMillis() - 90_000_000, "", 2, 2048);
            dump(new BackupsMenu(gui, List.of(b1, b2), null), admin, "backups", "Backup manager", "/pm gui backups");
            dump(new BackupMenu(gui, b1), admin, "backup", "One backup", "click a backup");
            dump(ConfirmMenu.builder(pm).question(gui.text("confirm-restore"))
                    .placeholders(dev.nexus.core.message.Placeholders.create().add("id", b1.id()).add("plugin", "NexusShop")
                            .add("new", 0).add("changed", 2).add("same", 1)).build(), admin, "confirm-restore",
                    "Confirmation before a restore", "Restore button");
            pm.settings().raw().set("updates.enabled", true);
            long now = System.currentTimeMillis();
            pm.updates().remember(new UpdateResult("LuckPerms", "5.5.71", "5.6.0", UpdateResult.Status.UPDATE_AVAILABLE, "modrinth:luckperms", now - 120_000, "", ""));
            pm.updates().remember(new UpdateResult("PlaceholderAPI", "2.12.3", "2.12.3", UpdateResult.Status.UP_TO_DATE, "modrinth:placeholderapi", now - 120_000, "", ""));
            pm.updates().remember(new UpdateResult("Quests", "3.16.1", "", UpdateResult.Status.ERROR, "github:a/b", now - 120_000, "GitHub answered 403", ""));
            dump(new UpdatesMenu(gui), admin, "updates", "Update manager (checks switched on, sample results)", "/pm gui updates");
        } finally {
            MockBukkit.unmock();
        }
    }

    private static Check ok(String feature) {
        return new Check(feature, true, "");
    }

    private static IntegrationStatus status(String id, String installed, SupportLevel level, List<Check> checks, String note, String hook) {
        KnownPlugin k = new KnownPlugin(id, List.of(id), List.of(), true, id);
        return new IntegrationStatus(k, installed.isEmpty() ? List.of() : List.of(installed), level != SupportLevel.NOT_INSTALLED, level, checks,
                !checks.isEmpty(), note, hook);
    }
}
