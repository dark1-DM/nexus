package dev.nexus.mounts;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.mounts.command.MountCommands;
import dev.nexus.mounts.event.MountListener;
import dev.nexus.mounts.menu.GarageMenu;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.logging.Level;

/** NexusMounts: summonable horses with upgrades, a dash, and locks for vanilla horses. */
public class NexusMounts extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile mounts;
    private ConfigFile menus;
    private MessageBundle messages;
    private MountService service;
    private BukkitTask secondTask;
    private BukkitTask saveTask;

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
        mounts = nexus.configs().loadContent(this, "mounts.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        MountStore store;
        try {
            store = new MountStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the mount tables; disabling NexusMounts.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new MountService(this, nexus, store, MountSettings.kinds(mounts.getSection("mounts"), getLogger()), MountSettings.from(config), messages);
        service.hooks(MountHooks.create(getServer().getPluginManager()));
        getServer().getPluginManager().registerEvents(new MountListener(this, service), this);
        getServer().getServicesManager().register(MountService.class, service, this, ServicePriority.Normal);
        MountCommands.registerAll(this);
        int purged = 0;
        for (var w : getServer().getWorlds()) {
            purged += service.purgeStray(new ArrayList<Entity>(w.getEntities()));
        }
        if (purged > 0) {
            getLogger().info("Removed " + purged + " leftover mount entities.");
        }
        service.loadShared().exceptionally(t -> {
            getLogger().log(Level.WARNING, "Could not load horse locks", t);
            return null;
        });
        for (Player p : getServer().getOnlinePlayers()) {
            service.load(p);
        }
        secondTask = getServer().getScheduler().runTaskTimer(this, () -> {
            service.ruleTick();
            service.staminaTick();
        }, 20L, 20L);
        saveTask = getServer().getScheduler().runTaskTimer(this, service::saveDirty, 1200L, 1200L);
        nexus.capabilities().provide("rpg.mounts", getName());
        nexus.adminSections().register(new AdminSection("mounts", getName(), "Mounts", "Your garage", Material.SADDLE, "nexusmounts.use", p -> new GarageMenu(this).open(p)));
        nexus.modules().register(this, "mounts", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("mounts_out", String.valueOf(service.outCount()));
            out.put("mounts_summoned", String.valueOf(service.summoned()));
            out.put("mounts_downed", String.valueOf(service.downs()));
        });
        getLogger().info("Loaded " + service.kinds().size() + " mount kinds.");
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        for (BukkitTask t : new BukkitTask[]{secondTask, saveTask}) {
            if (t != null) {
                t.cancel();
            }
        }
        if (service != null) {
            service.shutdown();
        }
        HandlerList.unregisterAll(this);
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
        mounts.reload();
        menus.reload();
        messages.reload();
        service.update(MountSettings.kinds(mounts.getSection("mounts"), getLogger()), MountSettings.from(config));
        nexus.commands().unregisterAll(this);
        MountCommands.registerAll(this);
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

    public MountService service() {
        return service;
    }
}
