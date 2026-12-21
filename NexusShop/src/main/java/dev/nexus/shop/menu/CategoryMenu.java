package dev.nexus.shop.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.shop.NexusShop;
import dev.nexus.shop.ShopCategory;
import dev.nexus.shop.ShopItem;
import dev.nexus.shop.Transaction;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Items of one category. A click opens the quantity menu (works on Bedrock). With {@code menu.quick-actions},
 * Java players can right-click to sell one unit and shift-right-click to sell all of that item.
 */
public final class CategoryMenu extends PaginatedMenu {

    private final NexusShop plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final String categoryId;
    private final boolean editing;
    private SortMode sort = SortMode.SHOP;
    private boolean affordableOnly;

    /** Ways to order the items of a category. {@link #SHOP} keeps the order of shop.yml. */
    enum SortMode {
        SHOP, NAME, BUY_LOW, BUY_HIGH, SELL_HIGH;

        SortMode next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    public CategoryMenu(NexusShop plugin, Player viewer, String categoryId) {
        this(plugin, viewer, categoryId, false);
    }

    /** Every category's items, filtered by {@code query} (null = ask on the search button). */
    public static CategoryMenu searchAll(NexusShop plugin, Player viewer, String query) {
        CategoryMenu menu = new CategoryMenu(plugin, MenuTemplate.from(plugin.menus().getSection("category")), viewer,
                null, false);
        menu.search(query);
        return menu;
    }

    /** {@code editing}: clicks open the item editor and an "add item" button replaces the balance. */
    public CategoryMenu(NexusShop plugin, Player viewer, String categoryId, boolean editing) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("category")), viewer, categoryId, editing);
    }

    private CategoryMenu(NexusShop plugin, MenuTemplate template, Player viewer, String categoryId, boolean editing) {
        super(plugin, template.title(Placeholders.create().parsed("category", categoryId == null
                ? plugin.messages().text("search.category", "Search", viewer)
                : plugin.shop().catalog().category(categoryId).map(ShopCategory::name).orElse(categoryId))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.categoryId = categoryId;
        this.editing = editing;
        template.configure(this);
    }

    public String categoryId() {
        return categoryId;
    }

    private Optional<ShopCategory> category() {
        return plugin.shop().catalog().category(categoryId);
    }

    @Override
    public boolean searchable() {
        return !editing;
    }

    /** The items this menu lists: one category, or (search menu) every item the viewer can use. */
    private List<ShopItem> shopItems() {
        if (categoryId == null) {
            if (search() == null) {
                return List.of();
            }
            return plugin.shop().catalog().search(search()).stream()
                    .filter(i -> plugin.shop().canAccess(viewer, i)).toList();
        }
        return category().map(ShopCategory::items).orElse(List.of());
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        double balance = plugin.nexus().economy().getBalance(viewer);
        List<ShopItem> visible = new ArrayList<>();
        for (ShopItem item : shopItems()) {
            if (!editing && item.permission() != null && !viewer.hasPermission(item.permission())) {
                continue;
            }
            if (categoryId != null && !matches(item.displayName(), item.id(), item.item().getType().name().replace('_', ' '))) {
                continue;
            }
            if (affordableOnly && !editing && !(item.canBuy() && plugin.shop().buyPrice(item) <= balance)) {
                continue;
            }
            visible.add(item);
        }
        sortItems(visible);
        for (ShopItem item : visible) {
            Placeholders ph = plugin.shop().placeholders(item, viewer);
            List<String> extra = new ArrayList<>();
            if (item.canBuy()) {
                extra.addAll(template.section().getStringList("buy-lines"));
            }
            if (item.canSell()) {
                extra.addAll(template.section().getStringList("sell-lines"));
            }
            if (plugin.shop().prices() != null && plugin.shop().prices().dynamic(item)) {
                extra.addAll(template.section().getStringList("market-lines"));
            }
            if (item.stock() != null) {
                if (item.stock().limitsStock() && item.canBuy()) {
                    extra.addAll(template.section().getStringList("stock-lines"));
                }
                if (item.stock().perPlayerBuy() >= 0 && item.canBuy()) {
                    extra.addAll(template.section().getStringList("buy-limit-lines"));
                }
                if (item.stock().perPlayerSell() >= 0 && item.canSell()) {
                    extra.addAll(template.section().getStringList("sell-limit-lines"));
                }
            }
            extra.addAll(editing ? plugin.menus().getStringList("editor.item-lines") : template.section().getStringList("hint-lines"));
            var stack = ItemBuilder.from(ItemBuilder.retype(template.item("item-entry", ph), item.item().getType()))
                    .addLore(extra, ph).build();
            stack.setAmount(Math.max(1, Math.min(item.unit(), stack.getMaxStackSize())));
            out.add(MenuItem.of(stack, click -> onClick(click, item)));
        }
        return out;
    }

    private void sortItems(List<ShopItem> items) {
        var shop = plugin.shop();
        switch (sort) {
            case NAME -> items.sort(java.util.Comparator.comparing(
                    i -> i.displayName().replaceAll("<[^>]*>", "").toLowerCase(java.util.Locale.ROOT)));
            // Items that can't be bought (or sold) go last whichever way the list runs.
            case BUY_LOW -> items.sort(java.util.Comparator.comparingDouble(
                    i -> i.canBuy() ? shop.buyPrice(i) / i.unit() : Double.MAX_VALUE));
            case BUY_HIGH -> items.sort(java.util.Comparator.comparingDouble(
                    i -> i.canBuy() ? -shop.buyPrice(i) / i.unit() : Double.MAX_VALUE));
            case SELL_HIGH -> items.sort(java.util.Comparator.comparingDouble(
                    i -> i.canSell() ? -shop.sellPrice(i) / i.unit() : Double.MAX_VALUE));
            default -> {
            }
        }
    }

    private void cycleSort(MenuClick click) {
        sort = sort.next();
        setPage(0);
        refresh();
    }

    private void toggleAffordable(MenuClick click) {
        affordableOnly = !affordableOnly;
        setPage(0);
        refresh();
    }

    private void onClick(MenuClick click, ShopItem item) {
        Player player = click.player();
        if (editing) {
            new ItemEditorMenu(plugin, item).parent(this).open(player);
            return;
        }
        boolean quick = plugin.settingsFile().getBoolean("menu.quick-actions", true)
                && !plugin.nexus().integrations().isBedrock(player.getUniqueId());
        if (quick && click.isRight() && item.canSell()) {
            int units = click.isShift() ? plugin.shop().ownedUnits(player, item) : 1;
            Transaction t = plugin.shop().sell(player, item, Math.max(1, units));
            plugin.shop().report(player, t);
            return;
        }
        new TransactionMenu(plugin, player, item).parent(this).open(player);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = Placeholders.create()
                .parsed("category", categoryId == null ? plugin.messages().text("search.category", "Search", viewer)
                        : category().map(ShopCategory::name).orElse(categoryId))
                .add("balance", plugin.nexus().economy().format(plugin.nexus().economy().getBalance(viewer)))
                .parsed("sort", template.section().getString("sort-names." + sort.name().toLowerCase(java.util.Locale.ROOT),
                        sort.name()))
                .parsed("affordable", template.section().getString(affordableOnly ? "filter-on" : "filter-off",
                        affordableOnly ? "on" : "off"));
        template.apply(this, ph, Map.of("sort", this::cycleSort, "affordable", this::toggleAffordable));
        if (editing) {
            for (int slot : template.slots('I')) {
                set(slot, MenuItem.of(dev.nexus.core.item.ItemParser.parse(plugin.menus().getSection("editor.add-item"), ph),
                        click -> addHeldItem(click.player())));
            }
        }
    }

    /** Adds the item in the admin's hand: asks for an id-free entry with prices typed in chat. */
    private void addHeldItem(Player player) {
        var hand = player.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.messages().send(player, "editor.hold-item");
            return;
        }
        var stack = hand.clone();
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("editor.prompt-buy", "Buy price?", player))
                .thenAccept(buyText -> buyText.ifPresent(b -> plugin.nexus().chatInput()
                        .request(player, plugin.messages().file().getString("editor.prompt-sell", "Sell price?"))
                        .thenAccept(sellText -> sellText.ifPresent(sl -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                            double buy = dev.nexus.shop.ShopEditor.parsePrice(b);
                            double sell = dev.nexus.shop.ShopEditor.parsePrice(sl);
                            if (Double.isNaN(buy) || Double.isNaN(sell) || (buy < 0 && sell < 0)) {
                                plugin.messages().send(player, "editor.bad-price");
                                open(player);
                                return;
                            }
                            String id = freeId(stack.getType().name().toLowerCase(java.util.Locale.ROOT));
                            plugin.editor().addItem(categoryId, id, stack, stack.getAmount(), buy, sell);
                            plugin.messages().send(player, "editor.item-added", Placeholders.of("id", id, "category", categoryId));
                            open(player);
                        })))));
    }

    private String freeId(String base) {
        String id = base.length() > 28 ? base.substring(0, 28) : base;
        String candidate = id;
        for (int i = 2; plugin.shop().catalog().find(categoryId, candidate).isPresent(); i++) {
            candidate = id + "_" + i;
        }
        return candidate;
    }
}
