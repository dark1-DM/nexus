package dev.nexus.scoreboard;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.scoreboard.command.ScoreboardCommands;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Level;

/** NexusScoreboard: sidebar and tab list text with layouts per world and permission. */
public class NexusScoreboard extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile layoutsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private BoardService boards;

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
        layoutsFile = nexus.configs().loadContent(this, "layouts.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            boards = new BoardService(this, nexus, new PrefStore(nexus.database()), messages);
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the scoreboard settings; disabling NexusScoreboard.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        applySettings();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(BoardService.class, boards, this, ServicePriority.Normal);
        ScoreboardCommands.registerAll(this);
        nexus.modules().register(this, "scoreboard", this::reload);
        boards.start();
        if (getServer().getPluginManager().getPlugin("TAB") != null) {
            getLogger().warning("TAB is installed too. Both plugins draw a sidebar and a tab list, so one will overwrite the other. "
                    + "Turn off the sidebar or the tab text in one of them.");
        }
    }

    private void applySettings() {
        Set<String> off = new HashSet<>(config.getStringList("disabled-worlds"));
        boards.configure(config.getInt("update-ticks", 10), config.getString("default-layout", "default"), config.getInt("max-lines", 15), off,
                config.getBoolean("sidebar.enabled", true), config.getBoolean("tab.enabled", true), config.getBoolean("sidebar.show-numbers", false),
                config.getString("tokens.default-rank", "Member"), config.getString("tokens.rank-format", "%s"));
        boards.skipUnresolved(config.getBoolean("skip-unresolved-lines", true));
        boards.layouts(LayoutSet.parse(layoutsFile.raw(), getLogger()));
        if (boards.layouts().get(config.getString("default-layout", "default")) == null) {
            getLogger().warning("default-layout points at a layout that layouts.yml does not define; players no layout fits get no board.");
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (boards != null) {
            boards.stop();
        }
        getServer().getServicesManager().unregisterAll(this);
        org.bukkit.event.HandlerList.unregisterAll((org.bukkit.plugin.Plugin) this);
        if (nexus != null) {
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    /** @return false when layouts.yml could not be read; the old layouts stay. */
    public boolean reload() {
        config.reload();
        layoutsFile.reload();
        menus.reload();
        messages.reload();
        boards.messages(messages);
        if (layoutsFile.error() != null) {
            getLogger().severe("layouts.yml is broken, the old layouts stay in use: " + layoutsFile.error());
            applyWithoutLayouts();
        } else {
            applySettings();
        }
        boards.restart();
        nexus.commands().unregisterAll(this);
        ScoreboardCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        return layoutsFile.error() == null;
    }

    private void applyWithoutLayouts() {
        LayoutSet keep = boards.layouts();
        applySettings();
        boards.layouts(keep);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        boards.forget(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // Draw at once instead of waiting up to a full interval for the first board.
        Player p = event.getPlayer();
        getServer().getScheduler().runTask(this, () -> {
            if (p.isOnline()) {
                boards.refresh(p);
            }
        });
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent event) {
        boards.refresh(event.getPlayer());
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

    public BoardService boards() {
        return boards;
    }
}
