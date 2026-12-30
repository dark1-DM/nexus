package dev.nexus.towns;

import dev.nexus.claims.NexusClaims;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.towns.command.TownCommands;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusTowns: governance over claims. Mayors, residents, plots, a treasury and tax that is collected exactly once. */
public class NexusTowns extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private TownService service;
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
        try {
            var claims = ((NexusClaims) getServer().getPluginManager().getPlugin("NexusClaims")).claims();
            service = new TownService(this, nexus, new TownStore(nexus.database()), claims, TownSettings.from(config));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the town tables; disabling NexusTowns.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(TownService.class, service, this, ServicePriority.Normal);
        TownCommands.registerAll(this);
        nexus.capabilities().provide("governance.towns", getName());
        nexus.modules().register(this, "towns", this::reload);
        // Settle what a crash left open once the economy has registered its ledger, then load the towns and give back lost claims.
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            int n = service.settle();
            getServer().getScheduler().runTask(this, () -> {
                service.open();
                int repaired = service.repairClaims();
                if (repaired > 0) {
                    getLogger().info("Claimed the founding chunk again for " + repaired + " town(s).");
                }
            });
            if (!nexus.journal().durable()) {
                getLogger().warning("NexusEconomy is not the server's economy: town money moves cannot be made crash-safe."
                        + (service.settings().requireAtomic() ? " They are refused until it is (config: require-atomic-economy)." : ""));
            }
            if (n > 0) {
                getLogger().info("Settled " + n + " town money move(s) left open by the last shutdown.");
            }
        }, 40L);
        // Tax every 5 minutes: cheap, and safe to repeat on every server, only the first try of a period charges.
        ticker = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            if (service.ready()) {
                int paid = service.collectTax(System.currentTimeMillis());
                if (paid > 0) {
                    getLogger().info("Collected town tax from " + paid + " resident(s).");
                }
            }
        }, 600L, 6000L);
        if (getServer().getPluginManager().isPluginEnabled("NexusAlliances")) {
            registerAlliances();
        }
    }

    private void registerAlliances() {
        var alliances = getServer().getServicesManager().load(dev.nexus.alliances.AllianceService.class);
        if (alliances == null) {
            return;
        }
        alliances.registerProvider(new TownOrgProvider(service));
        service.onRemoved(t -> alliances.orgRemoved(new dev.nexus.alliances.Org("town", t.id().toString(), t.name())));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Town t = service.town(p.getUniqueId());
        if (t != null) {
            Town.Resident r = t.resident(p.getUniqueId());
            if (r != null && !r.name().equals(p.getName())) {
                r.name(p.getName());
            }
            if (t.taxCents() > 0 && !t.mayor().equals(p.getUniqueId())) {
                messages.send(p, "info.tax-reminder", Placeholders.of("town", t.name(), "tax", Amounts.format(t.taxCents())));
            }
        } else if (service.invite(p.getUniqueId()) != null) {
            messages.send(p, "info.invited", Placeholders.of("town", service.invite(p.getUniqueId()).townName()));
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
        service.update(TownSettings.from(config));
        nexus.commands().unregisterAll(this);
        TownCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public TownService service() {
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
