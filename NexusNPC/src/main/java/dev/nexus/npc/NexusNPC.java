package dev.nexus.npc;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.npc.command.NpcCommands;
import dev.nexus.npc.menu.DialogMenu;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusNPC: player-like and mob NPCs with click actions, saved in the Nexus database. */
public class NexusNPC extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private ConfigFile dialogs;
    private MessageBundle messages;
    private NpcService npcs;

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
        dialogs = nexus.configs().loadContent(this, "dialogs.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            npcs = new NpcService(this, nexus, new NpcStore(nexus.database()));
            npcs.configure(config.getDouble("look-range", 6));
            npcs.loadFromStore();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the NPCs; disabling NexusNPC.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new NpcListener(this), this);
        getServer().getServicesManager().register(NpcService.class, npcs, this, ServicePriority.Normal);
        NpcCommands.registerAll(this);
        nexus.placeholders().register("npc", (player, params) -> params.equals("count") ? String.valueOf(npcs.all().size()) : null);
        nexus.modules().register(this, "npc", this::reload);
        // worlds are loaded by now
        getServer().getScheduler().runTask(this, npcs::start);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (npcs != null) {
            npcs.stop();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.placeholders().unregister("npc");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        dialogs.reload();
        messages.reload();
        npcs.configure(config.getDouble("look-range", 6));
        try {
            npcs.stop();
            npcs.loadFromStore();
            npcs.start();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not reload the NPCs.", e);
        }
        nexus.commands().unregisterAll(this);
        NpcCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /**
     * Opens a menu for a player: a dialog defined in dialogs.yml, or else the command listed under {@code menu-commands}
     * in config.yml run as the player (the Nexus plugins open their menus through their commands).
     */
    public void openMenu(Player player, String name) {
        String key = name.trim().toLowerCase(java.util.Locale.ROOT);
        if (dialogs.getSection(key) != null) {
            new DialogMenu(this, key).open(player);
            return;
        }
        String command = config.getString("menu-commands." + key, "");
        if (!command.isBlank()) {
            getServer().dispatchCommand(player, command);
            return;
        }
        messages.send(player, "npc.unknown-menu", Placeholders.of("menu", name));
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

    /** Dialog menus (dialogs.yml). */
    public ConfigFile dialogs() {
        return dialogs;
    }

    public MessageBundle messages() {
        return messages;
    }

    public NpcService npcs() {
        return npcs;
    }
}
