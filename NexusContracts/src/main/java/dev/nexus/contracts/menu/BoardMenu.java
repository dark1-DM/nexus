package dev.nexus.contracts.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.contracts.Contract;
import dev.nexus.contracts.NexusContracts;
import dev.nexus.contracts.command.ContractCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The open contracts, best reward first. Click a request to hand in the items; right click your own to cancel it. */
public final class BoardMenu extends PaginatedMenu {

    private final NexusContracts plugin;
    private final MenuTemplate template;
    private volatile List<Contract> loaded = List.of();
    private volatile boolean isLoaded;

    public BoardMenu(NexusContracts plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("board")));
    }

    private BoardMenu(NexusContracts plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().open(100).thenAccept(list -> {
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
        for (Contract c : loaded) {
            Placeholders ph = ContractCommands.line(c);
            Material m = c.type() == Contract.Type.BOUNTY ? Material.SKELETON_SKULL : c.item().getType();
            String lore = c.type() == Contract.Type.BOUNTY ? "bounty-item.lore" : "request-item.lore";
            var item = ItemBuilder.of(m).name(template.text(c.type() == Contract.Type.BOUNTY ? "bounty-item.name" : "request-item.name", "<white><what>"), ph)
                    .lore(template.lines(lore), ph).build();
            out.add(MenuItem.of(item, MenuItem.clicksIf(c.creator().equals(viewer().getUniqueId()), click -> {
                Player p = click.player();
                if (click.isRight() && c.creator().equals(p.getUniqueId())) {
                    plugin.service().cancel(p.getUniqueId(), false, c.id()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                        ContractCommands.report(plugin, p, r, 0);
                        onOpen(p);
                    }));
                } else if (c.type() != Contract.Type.BOUNTY) {
                    p.closeInventory();
                    ContractCommands.fulfill(plugin, p, c.id());
                }
            }, ClickType.RIGHT)));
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
