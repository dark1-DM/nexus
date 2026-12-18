package dev.nexus.store;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.store.command.StoreCommands;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusStore: a store paid in a premium currency (coins), with a GUI for players and an in-game editor for owners. */
public class NexusStore extends JavaPlugin implements Listener {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile storeFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private StoreService store;
    private StoreEditor editor;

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
        storeFile = nexus.configs().loadContent(this, "store.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            PurchaseStore purchases = new PurchaseStore(nexus.database());
            store = new StoreService(this, nexus, purchases, StoreCatalog.parse(storeFile.raw(), getLogger()), messages);
            applySettings();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the store tables; disabling NexusStore.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getOnlinePlayers().forEach(p -> store.purchases().load(p.getUniqueId()));
        getLogger().info("Loaded " + store.catalog().categories().size() + " categories with " + store.catalog().productCount() + " products.");
        warnIfNoCurrency();
        StoreCommands.registerAll(this);
        nexus.placeholders().register("store", (player, params) -> switch (params) {
            case "categories" -> String.valueOf(store.catalog().categories().size());
            case "products" -> String.valueOf(store.catalog().productCount());
            case "balance" -> player == null || player.getPlayer() == null ? null : store.format(store.balance(player.getPlayer()));
            default -> null;
        });
        nexus.adminSections().register(new AdminSection("store", getName(), "Coin store",
                "Products, prices and purchases", Material.EMERALD, StoreEditor.PERMISSION,
                p -> p.performCommand("store editor")));
        nexus.modules().register(this, "store", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("store_categories", String.valueOf(store.catalog().categories().size()));
            out.put("store_products", String.valueOf(store.catalog().productCount()));
        });
    }

    private void applySettings() {
        store.update(StoreCatalog.parse(storeFile.raw(), getLogger()), messages, config.getWord("currency", "coins").toLowerCase(java.util.Locale.ROOT),
                config.getBoolean("log-purchases", true), config.getBoolean("refund-on-failure", true));
    }

    /** The currency may be defined by a plugin that starts later, so this is checked once everything is loaded. */
    private void warnIfNoCurrency() {
        getServer().getScheduler().runTask(this, () -> {
            if (store.currency().isEmpty()) {
                getLogger().warning("The currency '" + store.currencyId() + "' does not exist (yet). Define it under currencies: in "
                        + "NexusEconomy's config.yml or change currency: in this plugin's config.yml. The store stays closed until then.");
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        store.purchases().load(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        store.purchases().forget(event.getPlayer().getUniqueId());
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus != null) {
            nexus.placeholders().unregister("store");
            nexus.adminSections().unregisterAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        storeFile.reload();
        menus.reload();
        messages.reload();
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        applySettings();
        nexus.commands().unregisterAll(this);
        StoreCommands.registerAll(this);
    }

    /** Re-reads the catalogue from store.yml without closing menus (used by the editor after each change). */
    public void rebuildCatalog() {
        applySettings();
    }

    public StoreEditor editor() {
        if (editor == null) {
            editor = new StoreEditor(this);
        }
        return editor;
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile storeFile() {
        return storeFile;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public StoreService store() {
        return store;
    }
}
