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
import dev.nexus.shop.ShopCategory;
import dev.nexus.shop.ShopItem;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The shop's main menu: one button per category (at its configured slot or the next free '.' slot) and Sell all. */
public final class ShopMenu extends Menu {

    private final NexusShop plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final boolean editing;

    public ShopMenu(NexusShop plugin, Player viewer) {
        this(plugin, viewer, false);
    }

    /** {@code editing} = the admin editor: every category is shown and opens in edit mode. */
    public ShopMenu(NexusShop plugin, Player viewer, boolean editing) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("main")), viewer, editing);
    }

    private ShopMenu(NexusShop plugin, MenuTemplate template, Player viewer, boolean editing) {
        super(plugin, editing ? plugin.messages().get("editor.title") : template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.editing = editing;
        template.configure(this);
    }

    @Override
    protected void render() {
        Placeholders ph = Placeholders.create()
                .add("balance", plugin.nexus().economy().format(plugin.nexus().economy().getBalance(viewer)))
                .add("categories", plugin.shop().catalog().categories().size());
        template.apply(this, ph, Map.of("sell-all", this::confirmSellAll, "search-all", this::searchAll));
        List<Integer> free = new ArrayList<>(template.slots('.'));
        for (ShopCategory category : plugin.shop().catalog().categories()) {
            if (!editing && !plugin.shop().canAccess(viewer, category)) {
                continue;
            }
            int slot = category.slot();
            if (slot < 0 || slot >= size()) {
                if (free.isEmpty()) {
                    continue;
                }
                slot = free.removeFirst();
            } else {
                free.remove((Integer) slot);
            }
            Placeholders cph = Placeholders.create().parsed("category", category.name()).add("items", category.items().size());
            var builder = ItemBuilder.from(ItemBuilder.retype(template.item("category-item", cph), category.icon()))
                    .addLore(category.description(), cph);
            if (editing) {
                builder.addLore(plugin.menus().getStringList("editor.category-lines"), cph.add("id", category.id()));
            }
            set(slot, builder.build(), MenuItem.clicksIf(editing, click -> {
                if (editing && click.isShift() && click.isRight()) {
                    ItemStack hand = click.player().getInventory().getItemInMainHand();
                    if (!hand.getType().isAir() && plugin.editor().setCategoryIcon(category.id(), hand.getType())) {
                        refresh();
                    }
                    return;
                }
                new CategoryMenu(plugin, viewer, category.id(), editing).parent(this).open(click.player());
            }, ClickType.SHIFT_RIGHT));
        }
    }

    /** Asks for a search text and lists the matching items of every category. */
    private void searchAll(MenuClick click) {
        Player player = click.player();
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("search.prompt",
                "<gray>Type what to search for (or cancel):", player)).thenAccept(input -> {
            if (player.isOnline()) {
                input.ifPresentOrElse(q -> CategoryMenu.searchAll(plugin, player, q).parent(this).open(player),
                        () -> open(player));
            }
        });
    }

    private void confirmSellAll(MenuClick click) {
        Player player = click.player();
        if (!plugin.nexus().permissions().has(player, "nexusshop.sell")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        Map<ShopItem, Integer> preview = plugin.shop().previewSellAll(player);
        if (preview.isEmpty()) {
            plugin.messages().send(player, "error.nothing-to-sell");
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        int items = 0;
        for (Map.Entry<ShopItem, Integer> e : preview.entrySet()) {
            items += e.getValue() * e.getKey().unit();
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.sell-all", "Sell <amount> items for <money>?"))
                .placeholders(Placeholders.create().add("amount", items)
                        .add("money", plugin.nexus().economy().format(plugin.shop().previewTotal(preview))))
                .parent(this)
                .onConfirm(p -> {
                    plugin.shop().reportSellAll(p, plugin.shop().sellAll(p));
                    open(p);
                })
                .open(player);
    }
}
