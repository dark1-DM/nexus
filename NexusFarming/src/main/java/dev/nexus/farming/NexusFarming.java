package dev.nexus.farming;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.farming.command.FarmCommands;
import dev.nexus.farming.event.FarmListener;
import dev.nexus.farming.menu.CropGuideMenu;
import org.bukkit.Material;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusFarming: custom crops that grow by the clock, with seasons, fertiliser, quality and sprinklers. */
public class NexusFarming extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile cropsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private FarmService service;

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
        cropsFile = nexus.configs().loadContent(this, "crops.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        FarmStore store;
        try {
            store = new FarmStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the farming tables; disabling NexusFarming.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new FarmService(this, nexus, store, messages, CropDef.load(cropsFile.getSection("crops"), getLogger()),
                FarmSettings.fertilisers(cropsFile.getSection("fertilisers"), getLogger()), FarmSettings.devices(cropsFile.getSection("devices"), getLogger()),
                FarmSettings.from(config));
        service.hooks(FarmHooks.create(getServer().getPluginManager()));
        try {
            service.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the planted crops; disabling NexusFarming.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new FarmListener(this, service), this);
        getServer().getServicesManager().register(FarmService.class, service, this, ServicePriority.Normal);
        FarmCommands.registerAll(this);
        service.start();
        for (var w : getServer().getWorlds()) {
            for (var c : w.getLoadedChunks()) {
                service.chunkLoaded(w, c.getX(), c.getZ());
            }
        }
        nexus.capabilities().provide("professions.farming", getName());
        nexus.adminSections().register(new AdminSection("farming", getName(), "Farming", "Crop guide", Material.WHEAT, "nexusfarming.use", p -> new CropGuideMenu(this).open(p)));
        nexus.modules().register(this, "farming", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("crops_tracked", String.valueOf(service.plotCount()));
            out.put("devices", String.valueOf(service.deviceCount()));
            out.put("planted", String.valueOf(service.planted()));
            out.put("harvested", String.valueOf(service.harvests()));
            out.put("last_sweep_plots", String.valueOf(service.lastSweepPlots()));
        });
        getLogger().info("Loaded " + service.crops().size() + " crops and tracking " + service.plotCount() + " planted.");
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
        cropsFile.reload();
        menus.reload();
        messages.reload();
        service.update(CropDef.load(cropsFile.getSection("crops"), getLogger()), FarmSettings.fertilisers(cropsFile.getSection("fertilisers"), getLogger()),
                FarmSettings.devices(cropsFile.getSection("devices"), getLogger()), FarmSettings.from(config));
        service.start();
        nexus.commands().unregisterAll(this);
        FarmCommands.registerAll(this);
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

    public FarmService service() {
        return service;
    }
}
