package dev.nexus.mentors;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.mentors.command.MentorCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusMentors: experienced players guide new ones, with a pair chat staff can read, a report command and capped rewards. */
public class NexusMentors extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private MentorService service;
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
        MentorStore store;
        try {
            store = new MentorStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the mentor tables; disabling NexusMentors.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new MentorService(this, nexus, store, config, messages, MentorSettings.from(config), System::currentTimeMillis);
        getServer().getPluginManager().registerEvents(new MentorListener(this, service), this);
        getServer().getServicesManager().register(MentorService.class, service, this, ServicePriority.Normal);
        MentorCommands.registerAll(this);
        for (var online : getServer().getOnlinePlayers()) {
            service.load(online);
        }
        nexus.placeholders().register("mentors", (player, params) -> {
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "role" -> service.pairOfMentee(player.getUniqueId()).isPresent() ? "mentee" : service.isActiveMentor(player.getUniqueId()) ? "mentor" : "";
                case "mentees" -> String.valueOf(service.pairsOfMentor(player.getUniqueId()).size());
                default -> null;
            };
        });
        nexus.capabilities().provide("social.mentors", getName());
        nexus.modules().register(this, "mentors", this::reload);
        ticker = getServer().getScheduler().runTaskTimer(this, service::tick, 1200L, 1200L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        if (service != null) {
            for (var online : getServer().getOnlinePlayers()) {
                service.unload(online.getUniqueId());
            }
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
        service.update(MentorSettings.from(config));
        nexus.commands().unregisterAll(this);
        MentorCommands.registerAll(this);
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

    public MentorService service() {
        return service;
    }
}
