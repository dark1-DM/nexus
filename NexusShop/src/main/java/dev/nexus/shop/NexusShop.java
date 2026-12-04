package dev.nexus.shop;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.shop.command.ShopCommands;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusShop: a server shop with categories, buying and selling through a GUI. Requires NexusCore and an economy. */
public class NexusShop extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile shopFile;
    private ShopEditor editor;
    private ConfigFile menus;
    private MessageBundle messages;
    private ShopService shop;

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
        if (!nexus.versions().require(this, 6)) { // needs per-player database ordering (NexusCore 2.0)
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        shopFile = nexus.configs().loadContent(this, "shop.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        ShopCatalog catalog = ShopCatalog.parse(shopFile, getLogger());
        try {
            shop = new ShopService(nexus, catalog, messages, config.getBoolean("log-transactions", true));
            StockService stock = new StockService(this, nexus.database());
            shop.stock(stock);
            PriceService prices = new PriceService(this, nexus.database());
            prices.configure(config);
            shop.prices(prices);
            getServer().getPluginManager().registerEvents(stock, this);
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the shop tables; disabling NexusShop.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Loaded " + catalog.categories().size() + " categories with " + catalog.allItems().size() + " items.");
        if (!nexus.economy().isAvailable()) {
            getLogger().warning("No economy plugin found (install Vault and an economy plugin). Buying and selling are disabled until one is available.");
        }
        ShopCommands.registerAll(this);
        nexus.placeholders().register("shop", (player, params) -> switch (params) {
            case "categories" -> String.valueOf(shop.catalog().categories().size());
            case "items" -> String.valueOf(shop.catalog().allItems().size());
            case "worth_hand" -> {
                var online = player == null ? null : player.getPlayer();
                if (online == null) {
                    yield null;
                }
                var hand = online.getInventory().getItemInMainHand();
                yield nexus.economy().format(Math.max(0, shop.worth(online, hand)));
            }
            default -> null;
        });
        nexus.modules().register(this, "shop", this::reload);
        nexus.modules().statistics(this, out -> out.put("shop_items", String.valueOf(shop.catalog().allItems().size())));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus != null) {
            nexus.placeholders().unregister("shop");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        shopFile.reload();
        menus.reload();
        messages.reload();
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        shop.update(ShopCatalog.parse(shopFile, getLogger()), messages, config.getBoolean("log-transactions", true));
        shop.prices().configure(config);
        nexus.commands().unregisterAll(this);
        ShopCommands.registerAll(this);
    }

    /** Re-reads the catalogue from shop.yml without closing menus (used by the editor after each change). */
    public void rebuildCatalog() {
        shop.update(ShopCatalog.parse(shopFile, getLogger()), messages, config.getBoolean("log-transactions", true));
    }

    public ShopEditor editor() {
        if (editor == null) {
            editor = new ShopEditor(this);
        }
        return editor;
    }

    public ConfigFile shopFile() {
        return shopFile;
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

    public ShopService shop() {
        return shop;
    }
}
