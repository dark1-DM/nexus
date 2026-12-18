package dev.nexus.store;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.Currency;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.InventoryUtil;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.Optional;
import java.util.logging.Level;

/** Buying: checks, payment, delivery and the purchase record. Call on the main thread. */
public final class StoreService {

    public enum Result {
        BOUGHT(null),
        NO_CURRENCY("error.no-currency"),
        NO_PERMISSION("error.no-permission"),
        LIMIT("error.limit"),
        NOT_ENOUGH("error.not-enough"),
        INVENTORY_FULL("error.inventory-full"),
        LOADING("error.loading"),
        FAILED("error.failed");

        private final String key;

        Result(String key) {
            this.key = key;
        }

        public String messageKey() {
            return key;
        }

        public boolean success() {
            return this == BOUGHT;
        }
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final PurchaseStore purchases;
    private volatile StoreCatalog catalog;
    private volatile MessageBundle messages;
    private volatile String currencyId;
    private volatile boolean logPurchases;
    private volatile boolean refund;

    public StoreService(Plugin plugin, NexusAPI nexus, PurchaseStore purchases, StoreCatalog catalog, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.purchases = purchases;
        this.catalog = catalog;
        this.messages = messages;
    }

    public void update(StoreCatalog catalog, MessageBundle messages, String currencyId, boolean logPurchases, boolean refund) {
        this.catalog = catalog;
        this.messages = messages;
        this.currencyId = currencyId;
        this.logPurchases = logPurchases;
        this.refund = refund;
    }

    public StoreCatalog catalog() {
        return catalog;
    }

    public PurchaseStore purchases() {
        return purchases;
    }

    public String currencyId() {
        return currencyId;
    }

    /** The store currency, if it exists and works right now. */
    public Optional<Currency> currency() {
        return nexus.economy().currencies().get(currencyId).filter(Currency::isAvailable);
    }

    public String format(double amount) {
        return currency().map(c -> c.format(amount)).orElse(String.valueOf(amount));
    }

    public double balance(Player player) {
        return currency().map(c -> c.balance(player)).orElse(0.0);
    }

    public boolean canSee(Player player, StoreCategory category) {
        return category.permission() == null || player.hasPermission(category.permission())
                || player.hasPermission("nexusstore.bypass.permission");
    }

    public boolean canSee(Player player, Product product) {
        return product.permission() == null || player.hasPermission(product.permission())
                || player.hasPermission("nexusstore.bypass.permission");
    }

    public boolean limitReached(Player player, Product product) {
        return product.limit() > 0 && !player.hasPermission("nexusstore.bypass.limit")
                && purchases.bought(player.getUniqueId(), product.key()) >= product.limit();
    }

    /** Placeholders for a product's texts, with the viewer's balance and purchase count. */
    public Placeholders placeholders(Product product, Player viewer) {
        Placeholders ph = Placeholders.create()
                .parsed("name", product.name())
                .add("id", product.id())
                .add("category", product.categoryId())
                .add("price", format(product.price()))
                .add("limit", product.limit() <= 0 ? messages.file().getString("unlimited", "unlimited") : String.valueOf(product.limit()))
                .add("product", plainName(product));
        if (viewer != null) {
            ph.add("balance", format(balance(viewer))).add("bought", purchases.bought(viewer.getUniqueId(), product.key()));
        }
        return ph;
    }

    private static String plainName(Product product) {
        return dev.nexus.core.message.TextFormatter.plain(dev.nexus.core.message.TextFormatter.parse(product.name()));
    }

    public Result buy(Player player, Product product) {
        Currency currency = currency().orElse(null);
        if (currency == null) {
            return Result.NO_CURRENCY;
        }
        if (!canSee(player, product) || !canSee(player, catalog.category(product.categoryId()).orElseThrow())) {
            return Result.NO_PERMISSION;
        }
        if (!purchases.loaded(player.getUniqueId())) {
            return Result.LOADING;
        }
        if (limitReached(player, product)) {
            return Result.LIMIT;
        }
        ItemStack stack = product.item();
        if (stack != null && !InventoryUtil.fits(player.getInventory(), stack, product.amount())) {
            return Result.INVENTORY_FULL;
        }
        if (!currency.has(player, product.price())) {
            return Result.NOT_ENOUGH;
        }
        if (product.price() > 0 && !currency.withdraw(player, product.price()).success()) {
            return Result.NOT_ENOUGH;
        }
        try {
            deliver(player, product);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Delivering " + product.key() + " to " + player.getName() + " failed.", e);
            if (refund && product.price() > 0) {
                currency.deposit(player, product.price());
                messages.send(player, "store.refunded", Placeholders.of("product", plainName(product), "price", format(product.price())));
            }
            return Result.FAILED;
        }
        purchases.record(player.getUniqueId(), product, product.price(), logPurchases);
        nexus.audit().record(player.getUniqueId(), player.getName(), plugin.getName(), "store.buy", product.key(),
                format(product.price()));
        return Result.BOUGHT;
    }

    private void deliver(Player player, Product product) {
        if (product.item() != null) {
            InventoryUtil.give(player.getInventory(), product.item(), product.amount());
        }
        for (String command : product.commands()) {
            String line = command.strip();
            if (line.startsWith("/")) {
                line = line.substring(1);
            }
            line = line.replace("{player}", player.getName()).replace("{uuid}", player.getUniqueId().toString());
            if (!line.isEmpty() && !Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line)) {
                plugin.getLogger().warning("The command '" + line + "' of " + product.key() + " did not run.");
            }
        }
        if (product.message() != null) {
            player.sendMessage(messages.format(product.message(), Placeholders.of("player", player.getName()), player));
        }
    }

    /** Sends the outcome of a purchase to the player. */
    public void report(Player player, Product product, Result result) {
        Placeholders ph = placeholders(product, player);
        if (result == Result.NO_CURRENCY) {
            ph.add("currency", currencyId);
        }
        if (result == Result.BOUGHT) {
            messages.send(player, "store.bought", ph);
            nexus.sounds().play(player, "purchase");
        } else {
            messages.send(player, result.messageKey(), ph);
            nexus.sounds().play(player, "error");
        }
    }
}
