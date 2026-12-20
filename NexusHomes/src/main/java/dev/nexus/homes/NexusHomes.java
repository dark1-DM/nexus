package dev.nexus.homes;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.homes.command.HomesCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** NexusHomes: personal homes with a full GUI. Requires NexusCore. */
public class NexusHomes extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private HomeService homes;
    private dev.nexus.core.economy.SlotPurchases slots;
    private dev.nexus.homes.importer.EssentialsHomesImporter importer;
    private BukkitTask purgeTask;

    @Override
    public void onEnable() {
        // Checked before any NexusCore class is touched: if NexusCore (or NexusMenus) failed to start, their classes
        // are gone and using them would only end in NoClassDefFoundError.
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 11)) { // slot purchases (NexusCore API 11)
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        HomeRepository repository;
        try {
            repository = new HomeRepository(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the homes table; disabling NexusHomes.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        homes = new HomeService(this, nexus, repository, HomeSettings.from(config, getLogger()), messages);
        try {
            slots = new dev.nexus.core.economy.SlotPurchases(nexus, "homes");
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the slot purchases table; disabling NexusHomes.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        homes.attachSlots(slots);
        importer = new dev.nexus.homes.importer.EssentialsHomesImporter(this, repository);
        getServer().getPluginManager().registerEvents(homes, this);
        for (Player online : getServer().getOnlinePlayers()) {
            homes.load(online.getUniqueId());
            slots.load(online.getUniqueId());
            homes.loadShared(online.getUniqueId());
        }
        HomesCommands.registerAll(this);
        nexus.placeholders().register("homes", (player, params) -> {
            if (player == null || !homes.isLoaded(player.getUniqueId())) {
                return null;
            }
            return switch (params) {
                case "count" -> String.valueOf(homes.homes(player.getUniqueId()).size());
                case "limit" -> player.getPlayer() == null ? null : homes.limitText(player.getPlayer());
                case "names" -> homes.homes(player.getUniqueId()).stream().map(Home::name).collect(Collectors.joining(", "));
                case "remaining" -> {
                    Player p = player.getPlayer();
                    if (p == null) {
                        yield null;
                    }
                    int limit = homes.limit(p);
                    yield limit == PermissionService.UNLIMITED ? homes.limitText(p)
                            : String.valueOf(Math.max(0, limit - homes.homes(p.getUniqueId()).size()));
                }
                default -> null;
            };
        });
        nexus.modules().register(this, "homes", this::reload);
        purgeTask = getServer().getScheduler().runTaskTimer(this, homes::purgeOffline, 6000L, 6000L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        if (slots != null) {
            slots.close();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("homes");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    /** Reloads config, menus and messages and re-registers commands (names/aliases may have changed). */
    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        homes.update(HomeSettings.from(config, getLogger()), messages);
        nexus.commands().unregisterAll(this);
        HomesCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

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

    public dev.nexus.homes.importer.EssentialsHomesImporter importer() {
        return importer;
    }

    public HomeService homes() {
        return homes;
    }

    /** Names of the homes of a loaded player, for tab completion. */
    public List<String> homeNames(java.util.UUID owner) {
        return homes.homes(owner).stream().map(Home::name).toList();
    }
}
