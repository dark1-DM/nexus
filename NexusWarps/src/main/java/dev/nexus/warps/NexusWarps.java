package dev.nexus.warps;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.warps.command.WarpsCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;

/** NexusWarps: server warps and player warps with a full GUI. Requires NexusCore. */
public class NexusWarps extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private WarpService warps;
    private dev.nexus.core.economy.SlotPurchases slots;
    private dev.nexus.warps.importer.EssentialsWarpsImporter importer;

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
        WarpRepository repository;
        List<Warp> stored;
        WarpRatings ratings;
        try {
            repository = new WarpRepository(nexus.database());
            stored = repository.loadAll();
            ratings = new WarpRatings(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not load warps from the database; disabling NexusWarps.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        warps = new WarpService(nexus, repository, WarpSettings.from(config, getLogger()), messages);
        warps.ratings(ratings);
        try {
            slots = new dev.nexus.core.economy.SlotPurchases(nexus, "warps");
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the slot purchases table; disabling NexusWarps.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        warps.attachSlots(slots);
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
                slots.load(event.getPlayer().getUniqueId());
            }

            @org.bukkit.event.EventHandler
            public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
                slots.forget(event.getPlayer().getUniqueId());
            }
        }, this);
        for (org.bukkit.entity.Player online : getServer().getOnlinePlayers()) {
            slots.load(online.getUniqueId());
        }
        importer = new dev.nexus.warps.importer.EssentialsWarpsImporter(this);
        warps.load(stored);
        getLogger().info("Loaded " + stored.size() + " warps.");
        WarpsCommands.registerAll(this);
        nexus.placeholders().register("warps", (player, params) -> {
            if (params.equals("total")) {
                return String.valueOf(warps.all().size());
            }
            if (params.equals("server")) {
                return String.valueOf(warps.all().stream().filter(Warp::isServerWarp).count());
            }
            if (params.startsWith("visits_")) {
                return warps.get(params.substring(7)).map(w -> String.valueOf(w.visits())).orElse("0");
            }
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "owned" -> String.valueOf(warps.owned(player.getUniqueId()).size());
                case "limit" -> {
                    Player p = player.getPlayer();
                    yield p == null ? null : warps.limitText(p);
                }
                default -> null;
            };
        });
        nexus.modules().register(this, "warps", this::reload);
        nexus.modules().statistics(this, out -> {
            java.util.List<Warp> all = warps().all();
            out.put("warps", String.valueOf(all.size()));
            out.put("server_warps", String.valueOf(all.stream().filter(Warp::isServerWarp).count()));
        });
        WarpMapMarkers.register(this);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus != null) {
            nexus.placeholders().unregister("warps");
            nexus.maps().unregisterAll(this);
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    /** Reloads config, menus and messages and re-registers commands. Warps stay cached. */
    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        warps.update(WarpSettings.from(config, getLogger()), messages);
        nexus.commands().unregisterAll(this);
        WarpsCommands.registerAll(this);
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

    public dev.nexus.warps.importer.EssentialsWarpsImporter importer() {
        return importer;
    }

    public WarpService warps() {
        return warps;
    }
}
