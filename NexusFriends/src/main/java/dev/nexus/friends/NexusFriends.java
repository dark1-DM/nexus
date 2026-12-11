package dev.nexus.friends;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.social.BlockList;
import dev.nexus.friends.command.FriendCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusFriends: friend list, requests and the network's block list (also read by Chat, Mail and Trade). */
public class NexusFriends extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private FriendService service;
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
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        FriendsStore store;
        try {
            store = new FriendsStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the friends tables; disabling NexusFriends.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new FriendService(this, store, messages, FriendsSettings.from(config), System::currentTimeMillis);
        getServer().getPluginManager().registerEvents(new FriendsListener(this, service, messages), this);
        getServer().getServicesManager().register(FriendService.class, service, this, ServicePriority.Normal);
        getServer().getServicesManager().register(BlockList.class, service, this, ServicePriority.Normal);
        for (var online : getServer().getOnlinePlayers()) {
            service.load(online.getUniqueId());
        }
        FriendCommands.registerAll(this);
        nexus.capabilities().provide("social.friends", getName());
        nexus.capabilities().provide("social.blocklist", getName());
        nexus.modules().register(this, "friends", this::reload);
        purgeTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () ->
                store.purgeRequests(System.currentTimeMillis() - service.settings().requestExpireDays() * 86_400_000L), 1200L, 24L * 60 * 60 * 20);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (purgeTask != null) {
            purgeTask.cancel();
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
        service.update(FriendsSettings.from(config));
        nexus.commands().unregisterAll(this);
        FriendCommands.registerAll(this);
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

    public FriendService service() {
        return service;
    }
}
