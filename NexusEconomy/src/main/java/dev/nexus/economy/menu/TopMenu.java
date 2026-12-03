package dev.nexus.economy.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.Account;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The richest players (only when NexusEconomy holds the balances). Staff can click a head to manage the account. */
public final class TopMenu extends PaginatedMenu {

    private final NexusEconomy plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public TopMenu(NexusEconomy plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("top")), viewer);
    }

    private TopMenu(NexusEconomy plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("total", plugin.bank().format(plugin.ledger().totalMoney()))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
        permission("nexuseconomy.baltop");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        if (!plugin.bank().nexusActive()) {
            return List.of(MenuItem.display(template.item("unavailable-item",
                    Placeholders.of("provider", plugin.bank().providerName()))));
        }
        List<Account> top = plugin.ledger().top();
        List<MenuItem> out = new ArrayList<>(top.size());
        boolean manage = viewer.hasPermission("nexuseconomy.admin.set");
        for (int i = 0; i < top.size(); i++) {
            Account a = top.get(i);
            Placeholders ph = Placeholders.of("position", i + 1, "target", a.name(),
                    "target_balance", plugin.bank().format(a.balance()));
            ItemStack head = ItemBuilder.from(template.item("entry", ph))
                    .skullOwner(plugin.getServer().getOfflinePlayer(a.uuid())).build();
            out.add(manage ? MenuItem.of(head, c -> new AdminAccountMenu(plugin, a.uuid(), a.name()).parent(this).open(c.player()))
                    : MenuItem.display(head));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        int rank = plugin.ledger().rank(viewer.getUniqueId());
        template.apply(this, Placeholders.of("rank", rank == 0 ? "-" : String.valueOf(rank),
                "total", plugin.bank().format(plugin.ledger().totalMoney())), Map.of());
    }
}
