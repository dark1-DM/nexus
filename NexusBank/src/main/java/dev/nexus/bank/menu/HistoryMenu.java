package dev.nexus.bank.menu;

import dev.nexus.bank.Amounts;
import dev.nexus.bank.BankStore;
import dev.nexus.bank.NexusBank;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The last 100 entries of the viewer's bank history. */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusBank plugin;
    private final MenuTemplate template;
    private volatile List<BankStore.Entry> loaded = List.of();
    private volatile boolean isLoaded;

    public HistoryMenu(NexusBank plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("history")));
    }

    private HistoryMenu(NexusBank plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().history(player.getUniqueId(), 0, 100).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory() != null && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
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
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (BankStore.Entry e : loaded) {
            Placeholders ph = Placeholders.create().add("kind", e.kind().toLowerCase(Locale.ROOT)).add("amount", Amounts.format(Math.abs(e.cents())))
                    .add("balance", Amounts.format(e.balanceAfter())).add("date", fmt.format(new java.util.Date(e.at()))).add("other", e.other());
            Material m = e.cents() >= 0 ? Material.LIME_DYE : Material.RED_DYE;
            out.add(MenuItem.display(ItemBuilder.of(m).name(template.text(e.cents() >= 0 ? "plus-item.name" : "minus-item.name", "<white><kind>"), ph)
                    .lore(template.lines("entry-item.lore"), ph).build()));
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
