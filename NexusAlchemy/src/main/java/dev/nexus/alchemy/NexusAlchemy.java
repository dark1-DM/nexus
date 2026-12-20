package dev.nexus.alchemy;

import dev.nexus.alchemy.command.AlchemyCommands;
import dev.nexus.alchemy.event.AlchemyListener;
import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.Material;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.Map;
import java.util.Random;
import java.util.logging.Level;

/** NexusAlchemy: custom potions from cauldron recipes, multi-dose flasks, aging barrels and potion sickness. */
public class NexusAlchemy extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile content;
    private ConfigFile menus;
    private MessageBundle messages;
    private AlchemyService service;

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
        content = nexus.configs().loadContent(this, "recipes.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        AlchemyStore store;
        try {
            store = new AlchemyStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the alchemy tables; disabling NexusAlchemy.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        var potions = Defs.potions(content.getSection("potions"), getLogger());
        service = new AlchemyService(this, nexus, store, messages, potions, Defs.recipes(content.getSection("recipes"), potions, getLogger()),
                Defs.ingredients(content.getSection("ingredients"), getLogger()), Defs.qualities(content.getSection("qualities")), AlchemySettings.from(config), new Random());
        service.hooks(AlchemyHooks.create(getServer().getPluginManager()));
        try {
            service.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the stations; disabling NexusAlchemy.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new AlchemyListener(this, service), this);
        getServer().getServicesManager().register(AlchemyService.class, service, this, ServicePriority.Normal);
        AlchemyCommands.registerAll(this);
        service.start();
        nexus.capabilities().provide("professions.alchemy", getName());
        nexus.adminSections().register(new AdminSection("alchemy", getName(), "Alchemy", "Recipe book", Material.BREWING_STAND, "nexusalchemy.use", p -> AlchemyCommands.openBook(this, p)));
        nexus.modules().register(this, "alchemy", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("stations", String.valueOf(service.stationCount()));
            out.put("flasks_brewed", String.valueOf(service.brewed()));
            out.put("doses_drunk", String.valueOf(service.drunk()));
        });
        getLogger().info("Loaded " + service.recipes().size() + " recipes, " + service.potions().size() + " potions and " + service.stationCount() + " stations.");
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
        content.reload();
        menus.reload();
        messages.reload();
        Map<String, Defs.PotionDef> potions = Defs.potions(content.getSection("potions"), getLogger());
        service.update(potions, Defs.recipes(content.getSection("recipes"), potions, getLogger()), Defs.ingredients(content.getSection("ingredients"), getLogger()),
                Defs.qualities(content.getSection("qualities")), AlchemySettings.from(config));
        nexus.commands().unregisterAll(this);
        AlchemyCommands.registerAll(this);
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

    public AlchemyService service() {
        return service;
    }
}
