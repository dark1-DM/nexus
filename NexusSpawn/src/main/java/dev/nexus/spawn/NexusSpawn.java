package dev.nexus.spawn;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.spawn.command.SpawnCommands;
import dev.nexus.spawn.listener.SpawnListener;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** NexusSpawn: spawn points, first-join spawn, join/quit messages, respawning at spawn and spawn protection. */
public class NexusSpawn extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile spawnsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private SpawnService spawns;
    private Onboarding onboarding;
    private SpawnProtection protection;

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
        config = nexus.configs().load(this, "config.yml");
        spawnsFile = nexus.configs().loadContent(this, "spawns.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        spawns = new SpawnService(this, nexus, spawnsFile);
        protection = new SpawnProtection(this);
        protection.migrateToRegions();
        onboarding = new Onboarding(this);
        getServer().getPluginManager().registerEvents(onboarding, this);
        if (spawns.all().isEmpty()) {
            getLogger().info("No spawn set yet: /spawn uses the main world's spawn. Stand at your spawn and use /setspawn.");
        }
        getServer().getPluginManager().registerEvents(new SpawnListener(this), this);
        SpawnCommands.registerAll(this);
        nexus.placeholders().register("spawn", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            Spawn best = online == null ? spawns.protectedSpawn() : spawns.chosen(online);
            return switch (params) {
                case "name" -> best == null ? "" : best.name();
                case "world" -> best == null ? "" : best.location().world();
                case "coordinates" -> best == null ? "" : best.location().coordinates();
                case "in_protection" -> online == null ? null
                        : messages.file().getString(protection.inside(online.getLocation()) ? "format.yes" : "format.no", "");
                case "unique_players" -> String.valueOf(getServer().getOfflinePlayers().length);
                default -> null;
            };
        });
        nexus.modules().register(this, "spawn", this::reload);
        SpawnMapMarkers.register(this);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (onboarding != null) {
            onboarding.stopAll();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("spawn");
            nexus.maps().unregisterAll(this);
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        spawnsFile.reload();
        menus.reload();
        messages.reload();
        spawns.load();
        protection.reload();
        protection.migrateToRegions();
        nexus.commands().unregisterAll(this);
        SpawnCommands.registerAll(this);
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

    public SpawnService spawns() {
        return spawns;
    }

    public Onboarding onboarding() {
        return onboarding;
    }

    public SpawnProtection protection() {
        return protection;
    }
}
