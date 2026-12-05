package dev.nexus.discord;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.discord.command.DiscordCommand;
import dev.nexus.discord.listener.GameListener;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * NexusDiscord: posts server events to Discord through DiscordSRV (when installed) or Discord webhooks, answers
 * Discord commands and shows account links. Needs no bot token of its own.
 */
public class NexusDiscord extends JavaPlugin implements Listener {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private static final String NONE = "\u0000";

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile formatsFile;
    private MessageBundle messages;
    private Formats formats;
    private DiscordService discord;
    private DiscordCommands discordCommands;
    private StatusUpdater status;
    private RoleSync roleSync;
    private AccountLinks links;
    private Runnable bridgeStop;
    private final Map<UUID, String> linkCache = new ConcurrentHashMap<>();
    private final AtomicInteger uniquePlayers = new AtomicInteger(-1);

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
        if (!nexus.versions().require(this, 4)) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        formatsFile = nexus.configs().loadContent(this, "formats.yml");
        messages = nexus.messages().load(this, "messages.yml");
        formats = new Formats(formatsFile);
        discord = new DiscordService(this);
        discordCommands = new DiscordCommands(this);
        status = new StatusUpdater(this);
        roleSync = new RoleSync(this);
        var pm = getServer().getPluginManager();
        if (pm.isPluginEnabled("DiscordSRV")) {
            hookDiscordSrv();
        }
        pm.registerEvents(new GameListener(this), this);
        pm.registerEvents(this, this);
        if (pm.isPluginEnabled("NexusAuction")) {
            pm.registerEvents(new dev.nexus.discord.hook.AuctionHook(this), this);
        }
        if (pm.isPluginEnabled("NexusCrates")) {
            pm.registerEvents(new dev.nexus.discord.hook.CrateHook(this), this);
        }
        if (pm.isPluginEnabled("NexusQuests")) {
            pm.registerEvents(new dev.nexus.discord.hook.QuestHook(this), this);
        }
        DiscordCommand.register(this);
        registerPlaceholders();
        nexus.modules().register(this, "discord", this::reload);
        status.start();
        roleSync.start();
        getLogger().info("Sending to Discord via " + discord.transportName() + ".");
        // After the server finished starting (the first tick).
        getServer().getScheduler().runTask(this, () -> discord.post("server-start", discord.base()));
        for (Player p : getServer().getOnlinePlayers()) {
            lookupLink(p.getUniqueId());
        }
    }

    private void hookDiscordSrv() {
        try {
            var transport = new dev.nexus.discord.hook.DiscordSrvTransport(config.getInt("transport.queue-size", 500),
                    m -> getLogger().warning(m));
            var b = new dev.nexus.discord.hook.DiscordSrvBridge(this, transport);
            discord.setDiscordSrv(transport);
            links = b;
            bridgeStop = b::stop;
            b.start();
            getLogger().info("Hooked into DiscordSRV.");
        } catch (LinkageError | RuntimeException e) {
            getLogger().warning("DiscordSRV is installed but could not be hooked (" + e + "); using webhooks only.");
            discord.setDiscordSrv(null);
            links = null;
        }
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("discord", (player, params) -> switch (params) {
            case "transport" -> discord.transportName();
            case "linked" -> {
                String n = player == null ? null : linkCache.get(player.getUniqueId());
                yield n == null || n.equals(NONE) ? "no" : "yes";
            }
            case "name" -> {
                String n = player == null ? null : linkCache.get(player.getUniqueId());
                yield n == null || n.equals(NONE) ? "" : n;
            }
            default -> null;
        });
    }

    /** DiscordSRV stops by itself without a bot token, and can be enabled or disabled later by plugin managers. */
    @EventHandler
    public void onPluginDisable(org.bukkit.event.server.PluginDisableEvent event) {
        if (event.getPlugin().getName().equals("DiscordSRV") && discord.discordSrv() != null) {
            unhookDiscordSrv();
            getLogger().info("DiscordSRV stopped; sending through webhooks only.");
        }
    }

    @EventHandler
    public void onPluginEnable(org.bukkit.event.server.PluginEnableEvent event) {
        if (event.getPlugin().getName().equals("DiscordSRV") && discord.discordSrv() == null) {
            hookDiscordSrv();
        }
    }

    private void unhookDiscordSrv() {
        if (bridgeStop != null) {
            try {
                bridgeStop.run();
            } catch (LinkageError | RuntimeException ignored) {
                // DiscordSRV is already gone
            }
        }
        var old = discord.discordSrv();
        discord.setDiscordSrv(null);
        links = null;
        bridgeStop = null;
        if (old != null) {
            old.close();
        }
    }

    @EventHandler
    public void onJoinLink(PlayerJoinEvent event) {
        lookupLink(event.getPlayer().getUniqueId());
        if (roleSync.enabled()) {
            Player p = event.getPlayer();
            getServer().getScheduler().runTaskLater(this, () -> {
                if (p.isOnline()) {
                    roleSync.sync(p);
                }
            }, 60L);
        }
    }

    @EventHandler
    public void onQuitLink(PlayerQuitEvent event) {
        linkCache.remove(event.getPlayer().getUniqueId());
        roleSync.forget(event.getPlayer().getUniqueId());
    }

    private void lookupLink(UUID uuid) {
        if (links == null) {
            return;
        }
        getServer().getScheduler().runTaskAsynchronously(this, () -> cacheLink(uuid, links.linkedName(uuid)));
    }

    public void cacheLink(UUID uuid, String name) {
        linkCache.put(uuid, name == null ? NONE : name);
    }

    /** Players who have ever joined, counting the one joining now (for the first-join message). */
    public int uniquePlayers() {
        if (uniquePlayers.get() < 0) {
            uniquePlayers.set(getServer().getOfflinePlayers().length);
        } else {
            uniquePlayers.incrementAndGet();
        }
        return uniquePlayers.get();
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus == null || discord == null) {
            return;
        }
        status.stop();
        roleSync.stop();
        discord.post("server-stop", discord.base());
        status.offline(2000);
        discord.shutdown(3000);
        if (bridgeStop != null) {
            try {
                bridgeStop.run();
            } catch (LinkageError | RuntimeException ignored) {
                // DiscordSRV is already gone
            }
        }
        nexus.placeholders().unregister("discord");
        nexus.modules().unregister(this);
        nexus.commands().unregisterAll(this);
    }

    public void reload() {
        config.reload();
        formatsFile.reload();
        messages.reload();
        discord.rebuildWebhook();
        status.start();
        roleSync.start();
        nexus.commands().unregisterAll(this);
        DiscordCommand.register(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile formatsFile() {
        return formatsFile;
    }

    public MessageBundle messages() {
        return messages;
    }

    public Formats formats() {
        return formats;
    }

    public DiscordService discord() {
        return discord;
    }

    public DiscordCommands discordCommands() {
        return discordCommands;
    }

    public RoleSync roleSync() {
        return roleSync;
    }

    public StatusUpdater status() {
        return status;
    }

    /** Account links, or null without DiscordSRV. */
    public AccountLinks links() {
        return links;
    }

    /** For tests: replaces the account links. */
    public void setLinks(AccountLinks links) {
        this.links = links;
    }
}
