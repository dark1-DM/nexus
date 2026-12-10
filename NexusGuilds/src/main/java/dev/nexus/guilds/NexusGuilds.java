package dev.nexus.guilds;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.guilds.command.GuildCommands;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusGuilds: persistent guilds with ranks, bank, levels, home, chat and a full GUI. Requires NexusCore and NexusMenus. */
public class NexusGuilds extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private GuildService guilds;
    private BukkitTask upkeepTask;
    private GuildSync sync;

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
        if (!nexus.versions().require(this, 8)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        GuildRepository repository;
        try {
            repository = new GuildRepository(nexus.database());
            guilds = new GuildService(this, nexus, repository, GuildSettings.from(config), messages);
            guilds.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not load the guilds; disabling NexusGuilds.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(guilds, this);
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void onChange(dev.nexus.guilds.event.GuildEvent event) {
                dev.nexus.guilds.menu.GuildMenus.refreshAll(NexusGuilds.this);
            }
        }, this);
        GuildCommands.registerAll(this);
        nexus.placeholders().register("guild", (player, params) -> {
            if (player == null) {
                return null;
            }
            var guild = guilds.guildOf(player.getUniqueId());
            return switch (params) {
                case "in_guild" -> String.valueOf(guild.isPresent());
                case "name" -> guild.map(Guild::name).orElse("");
                case "tag" -> guild.map(Guild::tag).orElse("");
                case "rank" -> guild.map(g -> g.member(player.getUniqueId()).rank().id()).orElse("");
                case "level" -> guild.map(g -> String.valueOf(g.level())).orElse("0");
                case "members" -> guild.map(g -> String.valueOf(g.size())).orElse("0");
                case "max_members" -> guild.map(g -> String.valueOf(guilds.maxMembers(g))).orElse("0");
                case "online" -> guild.map(g -> String.valueOf(guilds.onlineMembers(g).size())).orElse("0");
                case "bank" -> guild.map(g -> guilds.formatMoney(g.bank())).orElse("");
                case "leader" -> guild.map(Guild::leaderName).orElse("");
                case "motd" -> guild.map(Guild::motd).orElse("");
                case "tag_prefix" -> guild.map(g -> "[" + g.tag() + "] ").orElse("");
                default -> null;
            };
        });
        nexus.modules().register(this, "guilds", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("guilds", String.valueOf(guilds.guilds().size()));
            out.put("guild_members", String.valueOf(guilds.guilds().stream().mapToInt(Guild::size).sum()));
        });
        if (getServer().getPluginManager().isPluginEnabled("NexusNetwork")) {
            var reg = getServer().getServicesManager().getRegistration(dev.nexus.network.NetworkService.class);
            if (reg != null) {
                sync = new GuildSync(this, guilds, reg.getProvider());
                sync.start();
                getLogger().info("Guilds are kept in sync with the other servers through NexusNetwork.");
            }
        }
        upkeepTask = getServer().getScheduler().runTaskTimer(this, guilds::tick, 200L, 200L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (upkeepTask != null) {
            upkeepTask.cancel();
        }
        if (sync != null) {
            sync.stop();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("guild");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        guilds.update(GuildSettings.from(config), messages);
        nexus.commands().unregisterAll(this);
        GuildCommands.registerAll(this);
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

    /** The guild service, also usable by other plugins. */
    public GuildService guilds() {
        return guilds;
    }
}
