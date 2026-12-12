package dev.nexus.playershops;

import dev.nexus.playershops.command.ShopCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusPlayerShops: virtual player shops. Stock is held by the shop; money moves through the crash-safe money journal. */
public class NexusPlayerShops extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private ShopService service;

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
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        ShopStore store;
        try {
            store = new ShopStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the shop tables; disabling NexusPlayerShops.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new ShopService(this, nexus, store, ShopSettings.from(config));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(ShopService.class, service, this, ServicePriority.Normal);
        ShopCommands.registerAll(this);
        nexus.capabilities().provide("economy.playershops", getName());
        nexus.modules().register(this, "playershops", this::reload);
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            int n = service.recover();
            if (!nexus.journal().durable()) {
            getLogger().warning("NexusEconomy is not the server's economy: shop purchases cannot be made crash-safe, so buying is refused.");
            }
            if (n > 0) {
                getLogger().info("Settled " + n + " shop purchase(s) left open by the last shutdown.");
            }
        }, 40L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        service.store().pendingDeliveries(e.getPlayer().getUniqueId()).thenAccept(n -> {
            if (n > 0) {
                getServer().getScheduler().runTask(this, () -> {
                    if (e.getPlayer().isOnline()) {
                        messages.send(e.getPlayer(), "info.pending", dev.nexus.core.message.Placeholders.of("count", String.valueOf(n)));
                    }
                });
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        service.forget(e.getPlayer().getUniqueId());
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.journal().unregister(ShopService.SCOPE);
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        service.update(ShopSettings.from(config));
        nexus.commands().unregisterAll(this);
        ShopCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ShopService service() {
        return service;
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
}
