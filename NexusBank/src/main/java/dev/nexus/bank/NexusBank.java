package dev.nexus.bank;

import dev.nexus.bank.command.BankCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusBank: savings accounts kept apart from wallets, with capped daily interest and a crash-safe money path. */
public class NexusBank extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private BankService service;
    private BukkitTask interestTask;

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
        BankStore store;
        try {
            store = new BankStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the bank tables; disabling NexusBank.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new BankService(this, nexus, store, BankSettings.from(config));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(BankService.class, service, this, ServicePriority.Normal);
        BankCommands.registerAll(this);
        nexus.capabilities().provide("economy.bank", getName());
        nexus.modules().register(this, "bank", this::reload);
        // settle what a crash left open, once the economy has registered its ledger
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            int n = service.recover();
            if (!nexus.journal().durable()) {
            getLogger().warning("NexusEconomy is not the server's economy: bank moves cannot be made crash-safe. "
                        + (service.settings().requireAtomic() ? "Deposits and withdrawals are refused until it is (config: require-atomic-economy)." : "They go ahead anyway."));
            }
            if (n > 0) {
                getLogger().info("Settled " + n + " bank move(s) left open by the last shutdown.");
            }
        }, 40L);
        interestTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            long paid = service.payInterest(System.currentTimeMillis());
            if (paid > 0) {
                getLogger().info("Paid " + Amounts.format(paid) + " interest.");
            }
            service.store().purgeOlderThan(System.currentTimeMillis() - service.settings().keepHistoryDays() * 86_400_000L);
        }, 1200L, 72_000L);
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
        if (interestTask != null) {
            interestTask.cancel();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.journal().unregister(BankService.SCOPE);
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
        service.update(BankSettings.from(config));
        nexus.commands().unregisterAll(this);
        BankCommands.registerAll(this);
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

    public BankService service() {
        return service;
    }
}
