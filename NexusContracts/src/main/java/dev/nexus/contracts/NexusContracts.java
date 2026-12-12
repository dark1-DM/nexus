package dev.nexus.contracts;

import dev.nexus.contracts.command.ContractCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusContracts: item commissions, deliveries to a named player, and player bounties, all paid from escrow through the crash-safe money journal. */
public class NexusContracts extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private ContractService service;
    private BukkitTask expiryTask;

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
        ContractStore store;
        try {
            store = new ContractStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the contract tables; disabling NexusContracts.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new ContractService(this, nexus, store, ContractSettings.from(config));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(ContractService.class, service, this, ServicePriority.Normal);
        ContractCommands.registerAll(this);
        nexus.capabilities().provide("economy.contracts", getName());
        nexus.modules().register(this, "contracts", this::reload);
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            int n = service.recover();
            if (!nexus.journal().durable()) {
            getLogger().warning("NexusEconomy is not the server's economy: contracts cannot be made crash-safe, so they are refused.");
            }
            if (n > 0) {
                getLogger().info("Settled " + n + " contract move(s) left open by the last shutdown.");
            }
        }, 40L);
        expiryTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            int n = service.expireDue(System.currentTimeMillis());
            if (n > 0) {
                getLogger().info("Refunded " + n + " expired contract(s).");
            }
        }, 1200L, 6000L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        var killer = e.getEntity().getKiller();
        if (killer == null) {
            return;
        }
        service.bountyKill(killer.getUniqueId(), e.getEntity().getUniqueId()).thenAccept(n -> {
            if (n > 0) {
                getServer().getScheduler().runTask(this, () -> {
                    if (killer.isOnline()) {
                        messages.send(killer, "done.bounty", Placeholders.of("player", e.getEntity().getName(), "count", String.valueOf(n)));
                    }
                });
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        service.store().pendingDeliveries(e.getPlayer().getUniqueId()).thenAccept(n -> {
            if (n > 0) {
                getServer().getScheduler().runTask(this, () -> {
                    if (e.getPlayer().isOnline()) {
                        messages.send(e.getPlayer(), "info.pending", Placeholders.of("count", String.valueOf(n)));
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
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.journal().unregister(ContractService.SCOPE);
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
        service.update(ContractSettings.from(config));
        nexus.commands().unregisterAll(this);
        ContractCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ContractService service() {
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
