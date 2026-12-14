package dev.nexus.fishing;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.fishing.command.FishCommands;
import dev.nexus.fishing.event.FishListener;
import org.bukkit.Material;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.Random;
import java.util.logging.Level;

/** NexusFishing: catch tables, bait, hotspots, records, a collection log and tournaments. */
public class NexusFishing extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile fishFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private FishService service;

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
        fishFile = nexus.configs().loadContent(this, "fish.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        FishStore store;
        try {
            store = new FishStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the fishing tables; disabling NexusFishing.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new FishService(this, nexus, store, messages, FishDef.load(fishFile.getSection("fish"), getLogger()),
                FishSettings.baits(fishFile.getSection("baits"), getLogger()), FishSettings.from(config), new Random());
        service.update(service.fish(), service.baits(), service.settings(), config.getSection("tournament.prizes"), config.getSection("collection.milestones"));
        service.hooks(FishHooks.create(getServer().getPluginManager()));
        try {
            service.start();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the running tournament; disabling NexusFishing.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new FishListener(this, service), this);
        getServer().getServicesManager().register(FishService.class, service, this, ServicePriority.Normal);
        FishCommands.registerAll(this);
        nexus.capabilities().provide("professions.fishing", getName());
        nexus.adminSections().register(new AdminSection("fishing", getName(), "Fishing", "Collection log", Material.FISHING_ROD, "nexusfishing.use", p -> p.performCommand("fishing log")));
        nexus.modules().register(this, "fishing", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("fish_species", String.valueOf(service.fish().size()));
            out.put("catches", String.valueOf(service.catches()));
            out.put("bait_used", String.valueOf(service.baitUsed()));
            out.put("tournament", service.tournament() == null ? "none" : service.tournament().scoring.name());
        });
        getLogger().info("Loaded " + service.fish().size() + " catches and " + service.baits().size() + " baits.");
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
        fishFile.reload();
        menus.reload();
        messages.reload();
        service.update(FishDef.load(fishFile.getSection("fish"), getLogger()), FishSettings.baits(fishFile.getSection("baits"), getLogger()), FishSettings.from(config),
                config.getSection("tournament.prizes"), config.getSection("collection.milestones"));
        nexus.commands().unregisterAll(this);
        FishCommands.registerAll(this);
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

    public FishService service() {
        return service;
    }
}
