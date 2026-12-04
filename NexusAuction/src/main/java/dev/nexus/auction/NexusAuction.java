package dev.nexus.auction;

import dev.nexus.auction.command.AuctionCommands;
import dev.nexus.auction.menu.AuctionMenus;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;

/** NexusAuction: a player auction house with a full GUI. Requires NexusCore and an economy. */
public class NexusAuction extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private AuctionService auctions;
    private ListingRepository repository;
    private BukkitTask expiryTask;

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
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        List<Listing> open;
        java.util.Map<String, Bid> bids;
        try {
            repository = new ListingRepository(nexus.database(), getLogger());
            open = repository.loadOpen();
            bids = repository.loadBids();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not load the auction house from the database; disabling NexusAuction.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        auctions = new AuctionService(this, nexus, repository, AuctionSettings.from(config),
                AuctionCategories.from(config, getLogger()), messages);
        auctions.load(open);
        auctions.loadBids(bids);
        auctions.onChange(v -> AuctionMenus.refreshAll(this));
        getServer().getPluginManager().registerEvents(auctions, this);
        getLogger().info("Loaded " + open.stream().filter(Listing::isActive).count() + " active listings.");
        if (!nexus.economy().isAvailable()) {
            getLogger().warning("No economy plugin found (install Vault and an economy plugin). Listing and buying are disabled until one is available.");
        }
        AuctionCommands.registerAll(this);
        startExpiryTask();
        nexus.placeholders().register("auction", (player, params) -> switch (params) {
            case "active" -> String.valueOf(auctions.active(AuctionSort.NEWEST, null).size());
            case "listings" -> player == null ? null : String.valueOf(auctions.activeBy(player.getUniqueId()).size());
            case "collect" -> player == null ? null : String.valueOf(auctions.returns(player.getUniqueId()).size());
            case "limit" -> player == null || player.getPlayer() == null ? null : auctions.limitText(player.getPlayer());
            default -> null;
        });
        nexus.modules().register(this, "auction", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("auctions", String.valueOf(auctions().active(AuctionSort.NEWEST, null).size()));
        });
    }

    private void startExpiryTask() {
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        long period = Math.max(20L, config.getInt("listings.expiry-check-seconds", 30) * 20L);
        expiryTask = getServer().getScheduler().runTaskTimer(this, () -> auctions.expireDue(), 20L, period);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        if (auctions != null && !auctions.awaitPending(config.getInt("shutdown.await-writes-ms", 5000))) {
            getLogger().warning(auctions.pendingWrites() + " auction changes were still being written at shutdown; "
                    + "they finish in the background if the database allows it.");
        }
        if (nexus != null) {
            nexus.placeholders().unregister("auction");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        auctions.update(AuctionSettings.from(config), AuctionCategories.from(config, getLogger()), messages);
        nexus.commands().unregisterAll(this);
        AuctionCommands.registerAll(this);
        startExpiryTask();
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

    public AuctionService auctions() {
        return auctions;
    }

    public ListingRepository repository() {
        return repository;
    }
}
