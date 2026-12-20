package dev.nexus.votes;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.votes.command.VoteCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.logging.Level;

/** NexusVotes: vote rewards with a queue, streaks and server goals. */
public class NexusVotes extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private VoteService service;
    private VoteReceiver receiver;
    private BukkitTask purgeTask;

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
        if (!nexus.versions().require(this, 11)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        VoteStore store;
        try {
            store = new VoteStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the vote tables; disabling NexusVotes.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new VoteService(this, nexus, store, config, messages, VoteSettings.from(config), System::currentTimeMillis);
        getServer().getPluginManager().registerEvents(new VoteListener(this, service), this);
        getServer().getServicesManager().register(VoteService.class, service, this, ServicePriority.Normal);
        getServer().getServicesManager().register(dev.nexus.core.checklist.ChecklistProvider.class, new VoteChecklist(this), this,
                ServicePriority.Normal);
        VoteCommands.registerAll(this);
        startReceiver();
        if (VotifierBridge.register(this, service)) {
            getLogger().info("A Votifier plugin is installed: its votes are taken as well.");
        }
        for (var online : getServer().getOnlinePlayers()) {
            service.load(online);
            service.deliver(online);
        }
        nexus.placeholders().register("votes", (player, params) -> {
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "total" -> String.valueOf(service.total(player.getUniqueId()));
                case "month" -> String.valueOf(service.monthly(player.getUniqueId()));
                case "streak" -> String.valueOf(service.streak(player.getUniqueId()));
                default -> null;
            };
        });
        nexus.capabilities().provide("admin.votes", getName());
        nexus.modules().register(this, "votes", this::reload);
        purgeTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () ->
                store.purge(System.currentTimeMillis() - service.settings().queueExpireDays() * 86_400_000L), 1200L, 6L * 60 * 60 * 20);
    }

    private void startReceiver() {
        VoteSettings s = service.settings();
        if (!s.listen()) {
            return;
        }
        String token = s.token();
        if (token.isBlank()) {
            byte[] b = new byte[16];
            new SecureRandom().nextBytes(b);
            token = HexFormat.of().formatHex(b);
            config.set("listener.token", token);
            config.save();
            service.update(VoteSettings.from(config));
            getLogger().info("No vote token was set. A new one was written to config.yml (listener.token); give it to your voting sites.");
        }
        try {
            receiver = new VoteReceiver(getLogger(), token, service);
            receiver.start(s.host(), s.port());
            getLogger().info("Listening for votes on " + s.host() + ":" + receiver.port() + " (Votifier protocol 2).");
        } catch (IOException e) {
            receiver = null;
            getLogger().log(Level.WARNING, "Could not open the vote port " + s.port() + "; votes still arrive through a Votifier plugin or /vote test.", e);
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        if (receiver != null) {
            receiver.close();
        }
        getServer().getServicesManager().unregisterAll(this);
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
        service.update(VoteSettings.from(config));
        nexus.commands().unregisterAll(this);
        VoteCommands.registerAll(this);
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

    public VoteService service() {
        return service;
    }

    public VoteReceiver receiver() {
        return receiver;
    }
}
