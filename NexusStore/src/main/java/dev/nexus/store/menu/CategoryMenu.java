package dev.nexus.store.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.store.NexusStore;
import dev.nexus.store.Product;
import dev.nexus.store.StoreCategory;
import dev.nexus.store.StoreEditor;
import dev.nexus.store.StoreService;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** The products of one category. Clicking one asks for confirmation and buys it; in editor mode it opens the product editor. */
public final class CategoryMenu extends PaginatedMenu {

    private final NexusStore plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final String categoryId;
    private final boolean editing;

    public CategoryMenu(NexusStore plugin, Player viewer, String categoryId, boolean editing) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("category")), viewer, categoryId, editing);
    }

    private CategoryMenu(NexusStore plugin, MenuTemplate template, Player viewer, String categoryId, boolean editing) {
        super(plugin, titleOf(plugin, template, categoryId), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.categoryId = categoryId;
        this.editing = editing;
        template.configure(this);
        permission(editing ? StoreEditor.PERMISSION : "nexusstore.use");
    }

    private static net.kyori.adventure.text.Component titleOf(NexusStore plugin, MenuTemplate template, String categoryId) {
        String name = plugin.store().catalog().category(categoryId).map(StoreCategory::name).orElse(categoryId);
        return template.title(Placeholders.create().parsed("category", name));
    }

    private Optional<StoreCategory> category() {
        return plugin.store().catalog().category(categoryId);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        StoreCategory category = category().orElse(null);
        if (category == null) {
            return out;
        }
        StoreService store = plugin.store();
        for (Product product : category.products()) {
            if (!editing && !store.canSee(viewer, product)) {
                continue;
            }
            out.add(MenuItem.of(productItem(product), click -> {
                if (editing) {
                    new ProductEditorMenu(plugin, product).parent(this).open(click.player());
                } else {
                    buy(click.player(), product);
                }
            }));
        }
        return out;
    }

    private ItemStack productItem(Product product) {
        StoreService store = plugin.store();
        Placeholders ph = store.placeholders(product, viewer);
        ItemBuilder builder = ItemBuilder.from(template.item("product-item", ph));
        ItemStack base = builder.build();
        builder = ItemBuilder.from(dev.nexus.core.item.ItemBuilder.retype(base, product.displayMaterial()));
        builder.addLore(product.description(), ph);
        builder.addLore(List.of(plugin.menus().getString("category.price-line", "<gray>Price: <price>")), ph);
        if (product.limit() > 0) {
            builder.addLore(List.of(plugin.menus().getString("category.limit-line", "<gray>Bought: <bought>/<limit>")), ph);
        }
        String hint;
        if (editing) {
            hint = "category.editor-lines";
        } else if (store.limitReached(viewer, product)) {
            hint = "category.maxed-lines";
        } else if (store.currency().isPresent() && !store.currency().get().has(viewer, product.price())) {
            hint = "category.poor-lines";
        } else {
            hint = "category.hint-lines";
        }
        builder.addLore(plugin.menus().getStringList(hint), ph);
        return builder.build();
    }

    private void buy(Player player, Product product) {
        StoreService store = plugin.store();
        if (!player.hasPermission("nexusstore.buy")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        double threshold = plugin.settingsFile().getDouble("confirm-above", 0);
        if (threshold < 0 || product.price() < threshold) {
            finish(player, product);
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.buy", "Buy <product> for <price>?"))
                .placeholders(store.placeholders(product, player))
                .infoItem(productItem(product))
                .parent(this)
                .onConfirm(p -> finish(p, product))
                .open(player);
    }

    private void finish(Player player, Product product) {
        StoreService.Result result = plugin.store().buy(player, product);
        plugin.store().report(player, product, result);
        open(player);
    }

    @Override
    protected void renderFrame() {
        StoreCategory category = category().orElse(null);
        if (category == null) {
            return;
        }
        Placeholders ph = Placeholders.create().parsed("category", category.name())
                .add("balance", plugin.store().format(plugin.store().balance(viewer)));
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        if (editing) {
            handlers.put("add-product", this::addProduct);
            handlers.put("set-category-icon", this::setCategoryIcon);
            handlers.put("delete-category", this::deleteCategory);
        }
        template.apply(this, ph, handlers);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    private void setCategoryIcon(MenuClick click) {
        ItemStack hand = click.player().getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.messages().send(click.player(), "editor.hold-item");
            return;
        }
        if (plugin.editor().setCategoryIcon(categoryId, hand.getType())) {
            plugin.messages().send(click.player(), "editor.icon-set");
        }
    }

    private void deleteCategory(MenuClick click) {
        StoreCategory category = category().orElse(null);
        if (category == null) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete-category", "Delete <category>?"))
                .placeholders(Placeholders.create().parsed("category", category.name()).add("count", category.products().size()))
                .parent(this)
                .onConfirm(p -> {
                    if (plugin.editor().removeCategory(categoryId)) {
                        plugin.messages().send(p, "editor.category-removed", Placeholders.of("category", categoryId));
                    }
                    new StoreMenu(plugin, p, true).open(p);
                })
                .open(click.player());
    }

    private void addProduct(MenuClick click) {
        Player player = click.player();
        ItemStack hand = player.getInventory().getItemInMainHand().clone();
        ChatPrompt.ask(plugin, plugin.messages(), player, "editor.prompt-product-id", this, idText -> {
            String id = idText.strip().toLowerCase(Locale.ROOT);
            if (!StoreEditor.ID.matcher(id).matches() || plugin.store().catalog().find(categoryId, id).isPresent()) {
                plugin.messages().send(player, "editor.failed");
                return true;
            }
            plugin.nexus().chatInput().request(player, plugin.messages().text("editor.prompt-price", "Price?", player))
                    .thenAccept(priceText -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        if (priceText.isEmpty()) {
                            open(player);
                            return;
                        }
                        double price = StoreEditor.parsePrice(priceText.get());
                        if (Double.isNaN(price)) {
                            plugin.messages().send(player, "editor.bad-price");
                            open(player);
                            return;
                        }
                        if (plugin.editor().addProduct(categoryId, id, hand, true, price)) {
                            plugin.messages().send(player, "editor.product-added", Placeholders.of("product", id, "category", categoryId));
                            plugin.store().catalog().find(categoryId, id).ifPresent(prod ->
                                    new ProductEditorMenu(plugin, prod).parent(this).open(player));
                        } else {
                            plugin.messages().send(player, "editor.failed");
                            open(player);
                        }
                    }));
            return false;
        });
    }
}
