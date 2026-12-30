package dev.nexus.playershops.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.playershops.Amounts;
import dev.nexus.playershops.Listing;
import dev.nexus.playershops.NexusPlayerShops;
import dev.nexus.playershops.ShopService;
import dev.nexus.playershops.command.ShopCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One shop. Left click buys 1, right click buys a stack, shift click buys 8. The owner's own view shows management hints. */
public final class ShopMenu extends PaginatedMenu {

    private final NexusPlayerShops plugin;
    private final MenuTemplate template;
    private final UUID owner;
    private volatile List<Listing> loaded = List.of();
    private volatile boolean isLoaded;

    public ShopMenu(NexusPlayerShops plugin, UUID owner, String ownerName) {
        this(plugin, owner, MenuTemplate.from(plugin.menus().getSection("shop")), ownerName);
    }

    private ShopMenu(NexusPlayerShops plugin, UUID owner, MenuTemplate template, String ownerName) {
        super(plugin, template.title(Placeholders.create().add("owner", ownerName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.owner = owner;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().listingsOf(owner, false).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        boolean mine = viewer != null && viewer.getUniqueId().equals(owner);
        for (Listing l : loaded) {
            Placeholders ph = Placeholders.create().add("id", String.valueOf(l.id())).add("price", Amounts.format(l.priceCents())).add("stock", String.valueOf(l.stock()))
                    .add("owner", l.ownerName());
            ItemStack shown = ItemBuilder.from(l.item().clone()).lore(template.lines(mine ? "listing-item.lore-own" : "listing-item.lore"), ph).build();
            out.add(MenuItem.of(shown, MenuItem.clicksIf(!mine, click -> {
                if (mine) {
                    return;
                }
                int qty = click.isShift() ? 8 : click.isRight() ? l.item().getMaxStackSize() : 1;
                qty = Math.min(qty, Math.max(1, l.stock()));
                Player p = click.player();
                plugin.service().buy(p, l.id(), qty).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                    ShopCommands.report(plugin, p, r, 0);
                    if (r == ShopService.Result.OK) {
                        plugin.service().collect(p);
                    }
                    onOpen(p);
                }));
            }, ClickType.RIGHT, ClickType.SHIFT_LEFT)));
        }
        if (out.isEmpty() && isLoaded) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
