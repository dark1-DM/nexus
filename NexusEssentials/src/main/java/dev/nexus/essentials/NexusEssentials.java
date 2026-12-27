package dev.nexus.essentials;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.essentials.command.EssentialsCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Teleport requests, random teleport, /back, everyday commands and the dropped-item cleanup. */
public class NexusEssentials extends JavaPlugin {

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private TpaService tpa;
    private RtpService rtp;
    private BackService back;
    private AfkService afk;
    private ItemCleanup cleanup;
    private boolean dependenciesMissing;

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
        if (!nexus.versions().require(this, 11)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        tpa = new TpaService(this);
        rtp = new RtpService(this);
        back = new BackService(this);
        afk = new AfkService(this);
        cleanup = new ItemCleanup(this);
        if (getServer().getPluginManager().isPluginEnabled("NexusClaims")) {
            ClaimsHook.install(this, rtp);
        }
        for (Object listener : new Object[]{tpa, back, afk, cleanup, new TrashListener()}) {
            getServer().getPluginManager().registerEvents((org.bukkit.event.Listener) listener, this);
        }
        for (Player online : getServer().getOnlinePlayers()) {
            tpa.load(online);
            afk.active(online);
        }
        EssentialsCommands.registerAll(this);
        nexus.modules().register(this, "essentials", this::reload);
        tpa.start();
        afk.start();
        cleanup.start();
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing || nexus == null) {
            return;
        }
        getServer().getScheduler().cancelTasks(this);
        nexus.modules().unregister(this);
        nexus.commands().unregisterAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** Reloads config, menus and messages and re-registers commands (names and aliases may have changed). */
    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        nexus.commands().unregisterAll(this);
        EssentialsCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        cleanup.start();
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

    public TpaService tpa() {
        return tpa;
    }

    public RtpService rtp() {
        return rtp;
    }

    public BackService back() {
        return back;
    }

    public AfkService afk() {
        return afk;
    }

    public ItemCleanup cleanup() {
        return cleanup;
    }
}
