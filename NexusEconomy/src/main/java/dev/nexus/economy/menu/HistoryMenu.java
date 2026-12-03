package dev.nexus.economy.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.HistoryText;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.Transaction;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One account's transactions, newest first. Rows are loaded off the main thread when the menu opens. */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusEconomy plugin;
    private final MenuTemplate template;
    private final UUID account;
    private final String name;
    private volatile List<Transaction> rows;

    public HistoryMenu(NexusEconomy plugin, UUID account, String name) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("history")), account, name);
    }

    private HistoryMenu(NexusEconomy plugin, MenuTemplate template, UUID account, String name) {
        super(plugin, template.title(Placeholders.of("player", name)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.account = account;
        this.name = name;
        template.configure(this);
        permission("nexuseconomy.history");
    }

    @Override
    public boolean canOpen(Player player) {
        boolean own = player.getUniqueId().equals(account);
        return super.canOpen(player) && (own || player.hasPermission("nexuseconomy.history.others"));
    }

    @Override
    protected void onOpen(Player player) {
        if (rows != null) {
            return;
        }
        int max = Math.max(1, template.section().getInt("max-rows", 200));
        plugin.repository().history(account, 0, max).whenComplete((list, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    rows = error != null ? List.of() : list;
                    refresh();
                }));
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<Transaction> loaded = rows;
        if (loaded == null) {
            return List.of(MenuItem.display(template.item("loading-item", Placeholders.create())));
        }
        List<MenuItem> out = new ArrayList<>(loaded.size());
        for (Transaction t : loaded) {
            out.add(MenuItem.display(template.item(t.amount() >= 0 ? "in" : "out", HistoryText.placeholders(plugin, t))));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("player", name, "days", plugin.settings().retentionDays() == 0 ? "∞"
                : String.valueOf(plugin.settings().retentionDays())), Map.of());
    }
}
