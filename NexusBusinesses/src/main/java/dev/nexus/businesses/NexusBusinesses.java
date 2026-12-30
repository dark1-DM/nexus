package dev.nexus.businesses;

import dev.nexus.bank.BankService;
import dev.nexus.businesses.command.BusinessCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.event.DealCompletedEvent;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusBusinesses: owners, employees and payroll, with the money in Bank accounts. */
public class NexusBusinesses extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private BusinessService service;
    private BukkitTask ticker;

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
        BankService bank = getServer().getServicesManager().load(BankService.class);
        if (bank == null) {
            getLogger().severe("NexusBank has not registered its service, so " + getName() + " stays off.");
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            service = new BusinessService(this, nexus, new BusinessStore(nexus.database()), bank, BusinessSettings.from(config));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the business tables; disabling NexusBusinesses.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(BusinessService.class, service, this, ServicePriority.Normal);
        BusinessCommands.registerAll(this);
        nexus.capabilities().provide("economy.businesses", getName());
        nexus.modules().register(this, "businesses", this::reload);
        // Settle what a crash left open once the economy has registered its ledger, then load the businesses.
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            int n = service.settle();
            getServer().getScheduler().runTask(this, () -> {
                service.open();
                if (n > 0) {
                    getLogger().info("Settled " + n + " business founding(s) left open by the last shutdown.");
                }
            });
        }, 40L);
        // Payroll every 5 minutes: safe to repeat on every server, a period is paid once per employee.
        ticker = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            if (service.ready()) {
                int paid = service.runPayroll(System.currentTimeMillis());
                if (paid > 0) {
                    getLogger().info("Paid " + paid + " salaries.");
                }
            }
        }, 600L, 6000L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeal(DealCompletedEvent e) {
        service.recordSale(e.seller(), e.cents());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Business b = service.of(p.getUniqueId());
        if (b != null) {
            Business.Employee emp = b.employees().get(p.getUniqueId());
            if (emp != null && !emp.name().equals(p.getName())) {
                emp.name(p.getName());
            }
        } else if (service.invite(p.getUniqueId()) != null) {
            messages.send(p, "info.invited", Placeholders.of("business", service.invite(p.getUniqueId()).businessName()));
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (service != null) {
            service.close();
        }
        if (nexus != null) {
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
        service.update(BusinessSettings.from(config));
        nexus.commands().unregisterAll(this);
        BusinessCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public BusinessService service() {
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
