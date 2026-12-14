package dev.nexus.cooking;

import dev.nexus.cooking.command.CookingCommands;
import dev.nexus.cooking.event.CookingListener;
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

/** NexusCooking: pots, grills and cutting boards, recipes with quality, food buffs with caps, feasts and cookbooks. */
public class NexusCooking extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile content;
    private ConfigFile menus;
    private MessageBundle messages;
    private CookingService service;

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
        CookingStore store;
        try {
            store = new CookingStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the cooking tables; disabling NexusCooking.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        var dishes = Defs.dishes(content.getSection("dishes"), getLogger());
        service = new CookingService(this, nexus, store, messages, dishes, Defs.recipes(content.getSection("recipes"), dishes, getLogger()),
                Defs.cookbooks(content.getSection("cookbooks")), Defs.qualities(content.getSection("qualities")), CookingSettings.from(config), new Random());
        try {
            service.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the stations; disabling NexusCooking.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new CookingListener(this, service), this);
        getServer().getServicesManager().register(CookingService.class, service, this, ServicePriority.Normal);
        CookingCommands.registerAll(this);
        service.start();
        nexus.capabilities().provide("professions.cooking", getName());
        nexus.adminSections().register(new AdminSection("cooking", getName(), "Cooking", "Recipe book", Material.SMOKER, "nexuscooking.use", p -> CookingCommands.openBook(this, p)));
        nexus.modules().register(this, "cooking", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("stations", String.valueOf(service.stationCount()));
            out.put("dishes_cooked", String.valueOf(service.cooked()));
            out.put("dishes_eaten", String.valueOf(service.eaten()));
        });
        getLogger().info("Loaded " + service.recipes().size() + " recipes, " + service.dishes().size() + " dishes and " + service.stationCount() + " stations.");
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
        Map<String, Defs.Dish> dishes = Defs.dishes(content.getSection("dishes"), getLogger());
        service.update(dishes, Defs.recipes(content.getSection("recipes"), dishes, getLogger()), Defs.cookbooks(content.getSection("cookbooks")),
                Defs.qualities(content.getSection("qualities")), CookingSettings.from(config));
        nexus.commands().unregisterAll(this);
        CookingCommands.registerAll(this);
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

    public CookingService service() {
        return service;
    }
}
