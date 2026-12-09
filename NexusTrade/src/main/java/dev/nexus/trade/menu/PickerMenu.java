package dev.nexus.trade.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeResult;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Online players you can ask for a trade. */
public final class PickerMenu extends PaginatedMenu {

    private final NexusTrade plugin;
    private final MenuTemplate template;

    public PickerMenu(NexusTrade plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("picker")));
    }

    private PickerMenu(NexusTrade plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            if (viewer == null || target.equals(viewer) || !matches(target.getName())) {
                continue;
            }
            String state = plugin.trade().requestsDisabled(target.getUniqueId())
                    ? plugin.messages().text("menus.picker.state-off", "not accepting requests", viewer)
                    : plugin.trade().isTrading(target.getUniqueId())
                    ? plugin.messages().text("menus.picker.state-busy", "in a trade", viewer)
                    : plugin.messages().text("menus.picker.state-ok", "click to ask", viewer);
            out.add(MenuItem.of(TradeMenus.head(template.item("player-item", Placeholders.of("player", target.getName(), "state", state)),
                    target.getUniqueId()), click -> {
                TradeResult result = plugin.trade().request(click.player(), target);
                if (result.success() && !plugin.trade().isTrading(click.player().getUniqueId())) {
                    click.player().closeInventory();
                } else {
                    TradeMenus.report(plugin, click.player(), result);
                }
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
