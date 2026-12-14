package dev.nexus.mines;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.mines.command.MineCommands;
import dev.nexus.mines.event.MineListener;
import dev.nexus.mines.menu.MineListMenu;
import org.bukkit.Material;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusMines: regenerating mine areas with rich veins and pickaxe tiers. */
public class NexusMines extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile tablesFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private MineService service;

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
        tablesFile = nexus.configs().loadContent(this, "tables.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        MineStore store;
        try {
            store = new MineStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the mine table; disabling NexusMines.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new MineService(this, nexus, store, messages, MineTable.load(tablesFile.getSection("tables"), getLogger()), MineSettings.from(config));
        try {
            service.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the mines; disabling NexusMines.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new MineListener(this, service), this);
        getServer().getServicesManager().register(MineService.class, service, this, ServicePriority.Normal);
        MineCommands.registerAll(this);
        service.start();
        nexus.capabilities().provide("professions.mines", getName());
        nexus.adminSections().register(new AdminSection("mines", getName(), "Mines", "Mine areas", Material.IRON_PICKAXE, "nexusmines.use", p -> new MineListMenu(this).open(p)));
        nexus.modules().register(this, "mines", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("mines", String.valueOf(service.mines().size()));
            out.put("resets", String.valueOf(service.resets()));
            out.put("players_ejected", String.valueOf(service.ejected()));
        });
        getLogger().info("Loaded " + service.mines().size() + " mines and " + service.tables().size() + " block tables.");
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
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
        tablesFile.reload();
        menus.reload();
        messages.reload();
        service.update(MineTable.load(tablesFile.getSection("tables"), getLogger()), MineSettings.from(config));
        nexus.commands().unregisterAll(this);
        MineCommands.registerAll(this);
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

    public MineService service() {
        return service;
    }
}
