package dev.nexus.shop.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import dev.nexus.shop.NexusShop;
import dev.nexus.shop.ShopEditor;
import dev.nexus.shop.ShopItem;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Edits one shop item: buy and sell price (typed in chat, "off" disables), units per sale (left +1, right -1,
 * shift = 16), stock, restock time and per-player limits (typed in chat) and delete (with confirmation).
 * Changes are saved to shop.yml at once.
 */
public final class ItemEditorMenu extends Menu {

    private final NexusShop plugin;
    private final MenuTemplate template;
    private final String categoryId;
    private final String itemId;

    public ItemEditorMenu(NexusShop plugin, ShopItem item) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("item-editor")), item);
    }

    private ItemEditorMenu(NexusShop plugin, MenuTemplate template, ShopItem item) {
        super(plugin, template.title(Placeholders.create().add("item", item.displayName()).add("id", item.id())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.categoryId = item.categoryId();
        this.itemId = item.id();
        template.configure(this);
        permission(ShopEditor.PERMISSION);
    }

    private Optional<ShopItem> item() {
        return plugin.shop().catalog().find(categoryId, itemId);
    }

    @Override
    protected void render() {
        ShopItem item = item().orElse(null);
        if (item == null) {
            return;
        }
        Placeholders ph = plugin.shop().placeholders(item, viewerOrNull()).add("id", item.id()).add("category", categoryId);
        String off = plugin.messages().file().getString("editor.no-limit", "no limit");
        var rule = item.stock();
        ph.add("stock_amount", rule == null || rule.amount() < 0 ? off : String.valueOf(rule.amount()))
                .add("player_limit", rule == null || rule.perPlayerBuy() < 0 ? off : String.valueOf(rule.perPlayerBuy()))
                .add("player_sell_limit", rule == null || rule.perPlayerSell() < 0 ? off : String.valueOf(rule.perPlayerSell()))
                .add("restock_every", rule == null ? off : rule.restockMillis() <= 0
                        ? plugin.messages().file().getString("restock-never", "never")
                        : plugin.nexus().time().formatMillis(rule.restockMillis()));
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "set-buy", c -> askPrice(c.player(), true),
                "set-sell", c -> askPrice(c.player(), false),
                "unit", MenuItem.clicks(c -> changeUnit(c), ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT),
                "set-stock", c -> askStock(c.player(), "amount"),
                "set-player-limit", c -> askStock(c.player(), "per-player"),
                "set-player-sell-limit", c -> askStock(c.player(), "per-player-sell"),
                "set-restock", c -> askStock(c.player(), "restock"),
                "delete", c -> confirmDelete(c.player()));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.from(item.item().clone()).addLore(template.section().getStringList("item-lore"), ph).build());
        }
    }

    private void askPrice(Player player, boolean buy) {
        player.closeInventory();
        String prompt = plugin.messages().text(buy ? "editor.prompt-buy" : "editor.prompt-sell", "Price?", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            ShopItem item = item().orElse(null);
            if (item == null) {
                return;
            }
            if (text.isPresent()) {
                double price = ShopEditor.parsePrice(text.get());
                double newBuy = buy ? price : item.buyPrice();
                double newSell = buy ? item.sellPrice() : price;
                if (Double.isNaN(price) || !plugin.editor().setPrices(categoryId, itemId, newBuy, newSell)) {
                    plugin.messages().send(player, "editor.bad-price");
                } else {
                    plugin.messages().send(player, "editor.saved");
                }
            }
            open(player);
        }));
    }

    private Player viewerOrNull() {
        return viewer();
    }

    /** Asks for a stock setting in chat: a number or "off" (limits), or a duration or "never" (restock). */
    private void askStock(Player player, String key) {
        player.closeInventory();
        String prompt = plugin.messages().text("editor.prompt-" + key, "Value?", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (item().isEmpty()) {
                return;
            }
            if (text.isPresent()) {
                String t = text.get().trim().toLowerCase(java.util.Locale.ROOT);
                Object value;
                if (key.equals("restock")) {
                    long seconds = dev.nexus.core.util.TimeFormatter.parseSeconds(t);
                    value = t.equals("never") ? "never" : seconds > 0 ? t : null;
                } else if (t.equals("off") || t.equals("none") || t.equals("-")) {
                    value = -1;
                } else {
                    try {
                        int n = Integer.parseInt(t);
                        value = n < 0 ? null : n;
                    } catch (NumberFormatException e) {
                        value = null;
                    }
                }
                if (value == null || !plugin.editor().setStock(categoryId, itemId, key, value)) {
                    plugin.messages().send(player, "editor.bad-value");
                } else {
                    plugin.messages().send(player, "editor.saved");
                }
            }
            open(player);
        }));
    }

    private void changeUnit(MenuClick click) {
        ShopItem item = item().orElse(null);
        if (item == null) {
            return;
        }
        int step = click.isShift() ? 16 : 1;
        int unit = item.unit() + (click.isRight() ? -step : step);
        unit = Math.max(1, Math.min(unit, item.item().getMaxStackSize() * 36));
        if (unit != item.unit()) {
            plugin.editor().setUnit(categoryId, itemId, unit);
        }
        refresh();
    }

    private void confirmDelete(Player player) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete", "Delete <item>?"))
                .placeholders(Placeholders.create().add("item", item().map(ShopItem::displayName).orElse(itemId)))
                .parent(this)
                .onConfirm(p -> {
                    plugin.editor().removeItem(categoryId, itemId);
                    plugin.messages().send(p, "editor.item-removed", Placeholders.of("id", itemId, "category", categoryId));
                    new CategoryMenu(plugin, p, categoryId, true).open(p);
                })
                .open(player);
    }
}
