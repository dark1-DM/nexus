package dev.nexus.store.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.store.NexusStore;
import dev.nexus.store.Product;
import dev.nexus.store.StoreEditor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/** Edits one product: name, price, limit, permission, description, commands, message, icon and given item. Saved at once. */
public final class ProductEditorMenu extends Menu {

    private final NexusStore plugin;
    private final MenuTemplate template;
    private final String categoryId;
    private final String productId;

    public ProductEditorMenu(NexusStore plugin, Product product) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("product-editor")), product);
    }

    private ProductEditorMenu(NexusStore plugin, MenuTemplate template, Product product) {
        super(plugin, template.title(Placeholders.create().add("id", product.id())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.categoryId = product.categoryId();
        this.productId = product.id();
        template.configure(this);
        permission(StoreEditor.PERMISSION);
    }

    private Optional<Product> product() {
        return plugin.store().catalog().find(categoryId, productId);
    }

    @Override
    protected void render() {
        Product product = product().orElse(null);
        if (product == null) {
            return;
        }
        String none = plugin.messages().file().getString("none", "none");
        Placeholders ph = plugin.store().placeholders(product, viewer())
                .add("permission", product.permission() == null ? none : product.permission())
                .add("commands", product.commands().isEmpty() ? none : String.valueOf(product.commands().size()))
                .add("item", product.item() == null ? none : product.amount() + "× " + dev.nexus.menus.IconPickerMenu.pretty(product.item().getType()));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("set-name", c -> ask(c.player(), "editor.prompt-name", text -> plugin.editor().setName(categoryId, productId, text)));
        actions.put("set-price", c -> ask(c.player(), "editor.prompt-price", text -> {
            double price = StoreEditor.parsePrice(text);
            return !Double.isNaN(price) && plugin.editor().setPrice(categoryId, productId, price);
        }));
        actions.put("set-limit", c -> ask(c.player(), "editor.prompt-limit", text -> {
            try {
                return plugin.editor().setLimit(categoryId, productId, Integer.parseInt(text.strip()));
            } catch (NumberFormatException e) {
                return false;
            }
        }));
        actions.put("set-permission", c -> ask(c.player(), "editor.prompt-permission", text ->
                plugin.editor().setPermission(categoryId, productId, isNone(text) ? null : text)));
        actions.put("set-description", c -> ask(c.player(), "editor.prompt-description", text ->
                plugin.editor().addLine(categoryId, productId, "description", isClear(text) ? null : text)));
        actions.put("set-commands", c -> ask(c.player(), "editor.prompt-command", text ->
                plugin.editor().addLine(categoryId, productId, "commands", isClear(text) ? null : text)));
        actions.put("set-message", c -> ask(c.player(), "editor.prompt-message", text ->
                plugin.editor().setMessage(categoryId, productId, isNone(text) ? null : text)));
        actions.put("set-icon", this::setIcon);
        actions.put("set-item", this::setItem);
        actions.put("clear-item", c -> {
            plugin.editor().setItem(categoryId, productId, null);
            plugin.messages().send(c.player(), "editor.item-cleared");
            refresh();
        });
        actions.put("preview", c -> new CategoryMenu(plugin, c.player(), categoryId, false).parent(this).open(c.player()));
        actions.put("delete", c -> confirmDelete(c.player(), product));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.from(ItemBuilder.retype(new ItemStack(org.bukkit.Material.PAPER), product.displayMaterial()))
                    .name(product.name(), Placeholders.create())
                    .addLore(template.section().getStringList("item-lore"), ph).build());
        }
    }

    private static boolean isNone(String text) {
        String t = text.strip().toLowerCase(Locale.ROOT);
        return t.equals("none") || t.equals("-") || t.equals("off");
    }

    private static boolean isClear(String text) {
        return text.strip().equalsIgnoreCase("clear");
    }

    private void ask(Player player, String promptKey, Function<String, Boolean> save) {
        ChatPrompt.askValue(plugin, plugin.messages(), player, promptKey, this, save);
    }

    private void setIcon(MenuClick click) {
        ItemStack hand = click.player().getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.messages().send(click.player(), "editor.hold-item");
            return;
        }
        if (plugin.editor().setIcon(categoryId, productId, hand.getType())) {
            plugin.messages().send(click.player(), "editor.icon-set");
            refresh();
        }
    }

    private void setItem(MenuClick click) {
        Player player = click.player();
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.messages().send(player, "editor.hold-item");
            return;
        }
        if (plugin.editor().setItem(categoryId, productId, hand)) {
            plugin.messages().send(player, "editor.item-set");
            refresh();
        }
    }

    private void confirmDelete(Player player, Product product) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete", "Delete <product>?"))
                .placeholders(plugin.store().placeholders(product, player))
                .parent(this)
                .onConfirm(p -> {
                    if (plugin.editor().removeProduct(categoryId, productId)) {
                        plugin.messages().send(p, "editor.product-removed", Placeholders.of("product", productId, "category", categoryId));
                    }
                    new CategoryMenu(plugin, p, categoryId, true).parent(parent() == null ? null : parent().parent()).open(p);
                })
                .open(player);
    }
}
