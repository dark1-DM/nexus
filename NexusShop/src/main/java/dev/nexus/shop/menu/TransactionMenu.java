package dev.nexus.shop.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import dev.nexus.shop.NexusShop;
import dev.nexus.shop.ShopItem;
import dev.nexus.shop.Transaction;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Choose how many units to buy or sell. Buttons with {@code action: change:<n>} add or remove units
 * (e.g. change:-16, change:64). Plugin actions: buy, sell, sell-all.
 */
public final class TransactionMenu extends Menu {

    private final NexusShop plugin;
    private final MenuTemplate template;
    private final ShopItem item;
    private final Player viewer;
    private int units = 1;

    public TransactionMenu(NexusShop plugin, Player viewer, ShopItem item) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("transaction")), viewer, item);
    }

    private TransactionMenu(NexusShop plugin, MenuTemplate template, Player viewer, ShopItem item) {
        super(plugin, template.title(Placeholders.of("item", item.displayName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.item = item;
        this.viewer = viewer;
        template.configure(this);
    }

    public int units() {
        return units;
    }

    private int maxUnits() {
        return Math.max(1, plugin.settingsFile().getInt("menu.max-units", 64 * 36));
    }

    @Override
    protected void render() {
        Placeholders ph = plugin.shop().placeholders(item, viewer)
                .add("units", units)
                .add("owned", plugin.shop().ownedUnits(viewer, item) * item.unit())
                .add("amount", units * item.unit())
                .add("total_buy", item.canBuy() ? plugin.nexus().economy().format(units * plugin.shop().buyPrice(item)) : "-")
                .add("total_sell", item.canSell() ? plugin.nexus().economy().format(units * plugin.shop().sellPrice(item)) : "-")
                .add("balance", plugin.nexus().economy().format(plugin.nexus().economy().getBalance(viewer)));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("buy", click -> buy(click.player()));
        actions.put("sell", click -> finish(click.player(), plugin.shop().sell(click.player(), item, units)));
        actions.put("sell-all", click -> {
            int owned = plugin.shop().ownedUnits(click.player(), item);
            finish(click.player(), plugin.shop().sell(click.player(), item, Math.max(1, owned)));
        });
        ConfigurationSection items = template.section().getConfigurationSection("items");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                String action = items.getString(key + ".action", "").trim().toLowerCase(Locale.ROOT);
                if (action.startsWith("change:")) {
                    try {
                        int delta = Integer.parseInt(action.substring(7).replace("+", ""));
                        actions.put(action, click -> {
                            units = Math.max(1, Math.min(maxUnits(), units + delta));
                            refresh();
                        });
                    } catch (NumberFormatException e) {
                        plugin.getLogger().warning("menus.yml transaction: invalid action " + action);
                    }
                }
            }
        }
        template.apply(this, ph, actions);
        // Hide buy/sell buttons that don't apply to this item.
        if (!item.canBuy()) {
            hide('B');
        }
        if (!item.canSell()) {
            hide('S');
            hide('A');
        }
        for (int slot : template.slots('i')) {
            var shown = itemAt(slot);
            if (shown != null && shown.item() != null) {
                var stack = ItemBuilder.retype(shown.item(), item.item().getType());
                stack.setAmount(Math.max(1, Math.min(units * item.unit(), stack.getMaxStackSize())));
                set(slot, stack);
            }
        }
    }

    private void hide(char symbol) {
        var filler = template.item("unavailable-item", null);
        for (int slot : template.slots(symbol)) {
            set(slot, filler);
        }
    }

    /** Buys, asking first when the total is at least {@code confirm.buy-above} (0 = never ask). */
    private void buy(Player player) {
        double total = units * plugin.shop().buyPrice(item);
        double above = plugin.settingsFile().getDouble("confirm.buy-above", 0);
        if (above <= 0 || total < above || !item.canBuy()) {
            finish(player, plugin.shop().buy(player, item, units));
            return;
        }
        int amount = units;
        dev.nexus.menus.ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.buy", "Buy <amount>× <item> for <money>?"))
                .placeholders(plugin.shop().placeholders(item).add("amount", amount * item.unit())
                        .add("money", plugin.nexus().economy().format(total)))
                .infoItem(item.item().asQuantity(Math.max(1, Math.min(amount * item.unit(), item.item().getMaxStackSize()))))
                .parent(this)
                .onConfirm(p -> {
                    plugin.shop().report(p, plugin.shop().buy(p, item, amount));
                    open(p);
                })
                .open(player);
    }

    private void finish(Player player, Transaction t) {
        plugin.shop().report(player, t);
        refresh();
    }
}
