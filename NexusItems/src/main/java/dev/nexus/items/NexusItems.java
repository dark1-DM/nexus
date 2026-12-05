package dev.nexus.items;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.items.command.ItemCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** NexusItems: custom items with rarities, categories, abilities, effects, restrictions, recipes and an editor. */
public class NexusItems extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile itemsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private ItemCatalog catalog;
    private ItemFactory factory;
    private ItemVersions versions;
    private ItemService items;
    private ItemRecipes recipes;
    private ItemEditor editor;
    private BukkitTask effectsTimer;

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
        if (!nexus.versions().require(this, 3)) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        itemsFile = nexus.configs().loadContent(this, "items.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = ItemCatalog.load(itemsFile, config, getLogger());
        versions = new ItemVersions(this);
        versions.update(catalog);
        factory = new ItemFactory(this);
        items = new ItemService(this, nexus);
        recipes = new ItemRecipes(this);
        editor = new ItemEditor(this);
        nexus.customItems().register(new NexusItemProvider(this));
        getServer().getPluginManager().registerEvents(items, this);
        getServer().getPluginManager().registerEvents(recipes, this);
        getServer().getServicesManager().register(ItemService.class, items, this, ServicePriority.Normal);
        // Recipes may use items of other plugins, so they are registered once the server has started.
        getServer().getScheduler().runTask(this, () -> getLogger().info("Registered " + recipes.load() + " item recipes."));
        getLogger().info("Loaded " + catalog.size() + " custom items in " + catalog.categories().size() + " categories.");
        ItemCommands.registerAll(this);
        startTimer();
        registerPlaceholders();
        nexus.modules().register(this, "items", this::reload);
    }

    private void startTimer() {
        if (effectsTimer != null) {
            effectsTimer.cancel();
        }
        long t = Math.max(5, config.getLong("effects.interval-ticks", 20));
        effectsTimer = getServer().getScheduler().runTaskTimer(this, items::tickEffects, t, t);
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("items", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            ItemStack held = online.getInventory().getItemInMainHand();
            CustomItem item = factory.itemOf(held);
            if (params.equals("held_id")) {
                return item == null ? "" : item.id();
            }
            if (params.equals("held_name")) {
                return item == null ? "" : item.name();
            }
            if (params.equals("held_rarity")) {
                return item == null ? "" : item.rarity().name();
            }
            if (params.startsWith("count_")) {
                return String.valueOf(items.counts(online).getOrDefault(params.substring(6), 0));
            }
            if (params.startsWith("cooldown_")) {
                // cooldown_<item>_<ability>: item ids may contain '_', so try each split
                String rest = params.substring(9);
                for (int i = rest.indexOf('_'); i > 0; i = rest.indexOf('_', i + 1)) {
                    CustomItem it = catalog.get(rest.substring(0, i));
                    CustomItem.ItemAbility a = it == null ? null : it.ability(rest.substring(i + 1));
                    if (a != null) {
                        return String.valueOf((items.cooldown(online, it, a) + 999) / 1000);
                    }
                }
                return "0";
            }
            return null;
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (effectsTimer != null) {
            effectsTimer.cancel();
        }
        if (items != null) {
            items.shutdown();
        }
        if (recipes != null) {
            recipes.unload();
        }
        if (nexus != null) {
            nexus.customItems().unregister("nexus");
            getServer().getServicesManager().unregisterAll(this);
            nexus.placeholders().unregister("items");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        itemsFile.reload();
        menus.reload();
        messages.reload();
        catalog = ItemCatalog.load(itemsFile, config, getLogger());
        versions.update(catalog);
        recipes.load();
        startTimer();
        nexus.commands().unregisterAll(this);
        ItemCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        for (Player p : getServer().getOnlinePlayers()) {
            items.refreshInventory(p);
        }
    }

    /** After an editor change: rebuilds items and recipes (menus stay open). */
    public void rebuild() {
        catalog = ItemCatalog.load(itemsFile, config, getLogger());
        versions.update(catalog);
        recipes.load();
    }

    public ItemVersions versions() {
        return versions;
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile itemsFile() {
        return itemsFile;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public ItemCatalog catalog() {
        return catalog;
    }

    public ItemFactory factory() {
        return factory;
    }

    public ItemService items() {
        return items;
    }

    public ItemRecipes recipes() {
        return recipes;
    }

    public ItemEditor editor() {
        return editor;
    }
}
