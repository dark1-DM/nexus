package dev.nexus.store.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.store.NexusStore;
import dev.nexus.store.PurchaseStore;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** A player's latest purchases. The list is read from the database first, then the menu opens. */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusStore plugin;
    private final MenuTemplate template;
    private final List<PurchaseStore.Purchase> rows;

    /** Reads the purchases in the background and opens the menu when they are there. */
    public static void open(NexusStore plugin, Player player, Menu parent) {
        int size = plugin.settingsFile().getInt("history-size", 45);
        plugin.store().purchases().recent(player.getUniqueId(), size).whenComplete((rows, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    if (error != null) {
                        plugin.getLogger().warning("Could not read the purchases of " + player.getName() + ": " + error.getMessage());
                        plugin.messages().send(player, "command.log-failed");
                        return;
                    }
                    HistoryMenu menu = new HistoryMenu(plugin, rows);
                    if (parent != null) {
                        menu.parent(parent);
                    }
                    menu.open(player);
                }));
    }

    private HistoryMenu(NexusStore plugin, List<PurchaseStore.Purchase> rows) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("history")), rows);
    }

    private HistoryMenu(NexusStore plugin, MenuTemplate template, List<PurchaseStore.Purchase> rows) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.rows = rows;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (PurchaseStore.Purchase row : rows) {
            Placeholders ph = Placeholders.create().parsed("product", row.name())
                    .add("price", plugin.store().format(row.price()))
                    .add("time", plugin.nexus().time().formatDateTime(row.time()));
            out.add(MenuItem.display(ItemBuilder.from(template.item("entry", ph)).build()));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), java.util.Map.of());
    }
}
