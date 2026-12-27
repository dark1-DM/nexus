package dev.nexus.hub;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.event.NexusPlayerLoadedEvent;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.hub.catalog.GuideEntry;
import dev.nexus.hub.catalog.HubCatalog;
import dev.nexus.hub.command.HubCommands;
import dev.nexus.hub.menu.HubMenu;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/** NexusHub: the player-facing menu and guide for every installed Nexus plugin. Requires NexusCore and NexusMenus. */
public class NexusHub extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private ConfigFile catalogFile;
    private MessageBundle messages;
    private volatile HubCatalog catalog;
    private dev.nexus.hub.item.HotbarItem hotbarItem;

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 6)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        // Content file: copied once, never merged back, so entries an owner deleted stay deleted.
        catalogFile = nexus.configs().loadContent(this, "catalog.yml");
        catalog = HubCatalog.load(catalogFile.raw(), getLogger());
        getServer().getPluginManager().registerEvents(this, this);
        hotbarItem = new dev.nexus.hub.item.HotbarItem(this);
        getServer().getPluginManager().registerEvents(hotbarItem, this);
        HubCommands.registerAll(this);
        nexus.placeholders().register("hub", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null || !params.equals("available")) {
                return null;
            }
            return String.valueOf(visible(online, null).size());
        });
        nexus.modules().register(this, "hub", this::reload);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus != null) {
            nexus.placeholders().unregister("hub");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    /** Reloads config, menus, messages and the catalog, and registers the commands again (names may have changed). */
    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        catalogFile.reload();
        catalog = HubCatalog.load(catalogFile.raw(), getLogger());
        nexus.commands().unregisterAll(this);
        HubCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        getServer().getOnlinePlayers().forEach(hotbarItem::update);
    }

    @EventHandler
    public void onLoaded(NexusPlayerLoadedEvent event) {
        if (!event.isFirstJoin() || !config.getBoolean("first-join.hint", true)) {
            return;
        }
        Player player = event.getPlayer();
        long delay = Math.max(0, config.getInt("first-join.delay-ticks", 60));
        getServer().getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline()) {
                return;
            }
            messages.send(player, "hint.first-join", Placeholders.of("label", HubCommands.menuLabel(this)));
            if (config.getBoolean("first-join.open-menu", false)) {
                new HubMenu(this).open(player);
            }
        }, delay);
    }

    public dev.nexus.hub.item.HotbarItem hotbarItem() {
        return hotbarItem;
    }

    // ---------------------------------------------------------------- catalog helpers

    /** Entries of a category (or all) that are installed and that the player may use. */
    public List<GuideEntry> visible(Player player, String categoryId) {
        return catalog.visible(getServer().getPluginManager(), player, categoryId);
    }

    public String versionOf(GuideEntry entry) {
        Plugin target = entry.plugin().isBlank() ? null : getServer().getPluginManager().getPlugin(entry.plugin());
        return target == null ? getPluginMeta().getVersion() : target.getPluginMeta().getVersion();
    }

    public boolean showMissing() {
        return config.getBoolean("menu.show-missing", false);
    }

    /** Runs the plugin's command as the player (next tick, after the menu closed). */
    public void open(Player player, GuideEntry entry, dev.nexus.menus.Menu from) {
        if (!entry.hasCommand()) {
            return;
        }
        Placeholders ph = Placeholders.of("name", entry.name());
        if (!HubCatalog.installed(getServer().getPluginManager(), entry)) {
            messages.send(player, "guide.not-installed", ph);
            return;
        }
        if (!entry.permission().isBlank() && !player.hasPermission(entry.permission())) {
            messages.send(player, "guide.no-permission", ph);
            return;
        }
        dev.nexus.menus.PanelTrail.mark(player, from);
        player.closeInventory();
        getServer().getScheduler().runTask(this, () -> {
            if (player.isOnline()) {
                player.performCommand(entry.command());
            }
        });
    }

    /** Lists the plugin's commands in chat by running its own {@code help} sub-command. */
    public void showCommands(Player player, GuideEntry entry) {
        if (!entry.hasCommand() || !HubCatalog.installed(getServer().getPluginManager(), entry)) {
            return;
        }
        player.closeInventory();
        getServer().getScheduler().runTask(this, () -> {
            if (player.isOnline()) {
                player.performCommand(entry.baseCommand() + " help");
            }
        });
    }

    // ---------------------------------------------------------------- accessors

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public HubCatalog catalog() {
        return catalog;
    }
}
