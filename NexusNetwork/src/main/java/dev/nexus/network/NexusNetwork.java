package dev.nexus.network;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.network.command.NetworkCommands;
import dev.nexus.network.menu.ServersMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusNetwork: server registry, signed message bus, presence, locks and transfers over the shared database. */
public class NexusNetwork extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private NetworkService network;
    private volatile boolean running;
    private Thread poller;
    private BukkitTask heartbeatTask;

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
        NetworkStore store;
        try {
            store = new NetworkStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the network tables; disabling NexusNetwork.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            network = new NetworkService(this, store, NetworkSettings.from(config, "server-" + getServer().getPort()), System::currentTimeMillis);
        } catch (IllegalStateException e) {
            getLogger().severe(e.getMessage());
            getLogger().severe("NexusNetwork stays off so that no unsigned message can be sent or accepted. A secret you can use: " + SecretPolicy.generate());
            getLogger().severe("For one server on SQLite only, security.authentication: false turns signing off.");
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (nexus.database().type() == dev.nexus.core.database.DatabaseType.SQLITE) {
            getLogger().warning("NexusCore uses SQLite: servers cannot share it, so this server sees only itself. Set database.type to mysql in NexusCore's config.yml for a network.");
        }
        if (!network.signed()) {
            getLogger().warning("Bus messages are NOT signed (security.authentication is off or not set, single server). Anyone who can write to the "
                    + "database could send commands to this server. Set a secret and security.authentication: true before adding more servers.");
        }
        try {
            network.start();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not register this server; disabling NexusNetwork.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        network.onMaintenanceChange(on -> {
            if (on) {
                getServer().getScheduler().runTask(this, this::kickForMaintenance);
            }
        });
        network.subscribe("network.broadcast", true, (Message m) -> {
            for (var p : getServer().getOnlinePlayers()) {
                messages.send(p, "info.broadcast", dev.nexus.core.message.Placeholders.create().add("server", m.from()).add("message", m.payload()));
            }
        });
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(NetworkService.class, network, this, ServicePriority.Normal);
        NetworkCommands.registerAll(this);
        nexus.capabilities().provide("network.bus", getName());
        nexus.capabilities().provide("network.locks", getName());
        nexus.adminSections().register(new AdminSection("network", getName(), "Network", "Servers, maintenance and players across the network",
                Material.RESPAWN_ANCHOR, "nexusnetwork.use", p -> new ServersMenu(this).open(p)));
        nexus.modules().register(this, "network", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("network_server_id", network.serverId());
            out.put("network_rejected_messages", String.valueOf(network.rejectedCount()));
        });
        for (var p : getServer().getOnlinePlayers()) {
            getServer().getScheduler().runTaskAsynchronously(this, () -> network.playerJoined(p));
        }
        startThreads();
    }

    private void startThreads() {
        stopThreads();
        running = true;
        NetworkSettings s = network.settings();
        heartbeatTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            try {
                network.heartbeat();
                network.cleanup();
            } catch (SQLException e) {
                getLogger().log(Level.WARNING, "Heartbeat failed: " + e.getMessage());
            }
        }, s.heartbeatSeconds() * 20L, s.heartbeatSeconds() * 20L);
        // polling uses its own thread so the interval can be shorter than a tick and does not depend on the server's tick rate
        poller = new Thread(() -> {
            long sleep = s.pollMinMillis();
            while (running) {
                int handled = network.poll();
                sleep = handled > 0 ? s.pollMinMillis() : Math.min(s.pollMaxMillis(), sleep + 250);
                try {
                    Thread.sleep(sleep);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "NexusNetwork-bus");
        poller.setDaemon(true);
        poller.start();
    }

    private void stopThreads() {
        running = false;
        if (poller != null) {
            poller.interrupt();
            poller = null;
        }
        if (heartbeatTask != null) {
            heartbeatTask.cancel();
            heartbeatTask = null;
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(PlayerLoginEvent event) {
        if (network.maintenance() && !event.getPlayer().hasPermission("nexusnetwork.maintenance.bypass")) {
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER, dev.nexus.core.message.TextFormatter.parse(network.settings().maintenanceMessage()));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        var player = event.getPlayer();
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            network.playerJoined(player);
            network.arrivedFrom(player.getUniqueId()).ifPresent(from -> getServer().getScheduler().runTask(this,
                    () -> getServer().getPluginManager().callEvent(new TransferArrivedEvent(player, from))));
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        var id = event.getPlayer().getUniqueId();
        getServer().getScheduler().runTaskAsynchronously(this, () -> network.playerLeft(id));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        stopThreads();
        if (network != null) {
            network.stop();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.adminSections().unregisterAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        NetworkSettings fresh = NetworkSettings.from(config, "server-" + getServer().getPort());
        if (!fresh.serverId().equals(network.serverId())) {
            getLogger().warning("server.id changed: restart the server to use the new id (still '" + network.serverId() + "').");
            fresh = new NetworkSettings(network.serverId(), fresh.group(), fresh.tags(), fresh.connectHost(), fresh.connectPort(), fresh.secret(),
                    fresh.heartbeatSeconds(), fresh.staleSeconds(), fresh.pollMinMillis(), fresh.pollMaxMillis(), fresh.messageTtlSeconds(),
                    fresh.maxPayload(), fresh.maxSkewSeconds(), fresh.kickInMaintenance(), fresh.maintenanceMessage(), fresh.authentication());
        }
        try {
            network.update(fresh);
        } catch (IllegalStateException e) {
            getLogger().severe("Reload ignored, the previous network settings stay in force: " + e.getMessage());
            return;
        }
        nexus.commands().unregisterAll(this);
        NetworkCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        startThreads();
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

    public NetworkService network() {
        return network;
    }

    /** Kicks players without the bypass permission when maintenance is switched on (if configured). */
    public void kickForMaintenance() {
        if (!network.settings().kickInMaintenance()) {
            return;
        }
        Component msg = dev.nexus.core.message.TextFormatter.parse(network.settings().maintenanceMessage());
        for (var p : getServer().getOnlinePlayers()) {
            if (!p.hasPermission("nexusnetwork.maintenance.bypass")) {
                p.kick(msg);
            }
        }
    }
}
