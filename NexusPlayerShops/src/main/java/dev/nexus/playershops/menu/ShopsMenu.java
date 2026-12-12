package dev.nexus.playershops.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.playershops.NexusPlayerShops;
import dev.nexus.playershops.ShopStore;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every open shop with at least one listing. */
public final class ShopsMenu extends PaginatedMenu {

    private final NexusPlayerShops plugin;
    private final MenuTemplate template;
    private volatile List<ShopStore.Shop> loaded = List.of();
    private volatile boolean isLoaded;

    public ShopsMenu(NexusPlayerShops plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("shops")));
    }

    private ShopsMenu(NexusPlayerShops plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().openShops().thenAccept(list -> {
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
        for (ShopStore.Shop s : loaded) {
            Placeholders ph = Placeholders.create().add("owner", s.ownerName()).add("name", s.name()).add("count", String.valueOf(s.listings()));
            var head = ItemBuilder.of(Material.PLAYER_HEAD).name(template.text("shop-item.name", "<#9d8cff><bold><owner>"), ph).lore(template.lines("shop-item.lore"), ph).build();
            out.add(MenuItem.of(head, click -> new ShopMenu(plugin, s.owner(), s.ownerName()).parent(this).open(click.player())));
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
