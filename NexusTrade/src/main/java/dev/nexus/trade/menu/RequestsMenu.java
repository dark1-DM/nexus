package dev.nexus.trade.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeService;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Requests waiting for you: left click accepts, right click declines. */
public final class RequestsMenu extends PaginatedMenu {

    private final NexusTrade plugin;
    private final MenuTemplate template;

    public RequestsMenu(NexusTrade plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("requests")));
    }

    private RequestsMenu(NexusTrade plugin, MenuTemplate template) {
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
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        long now = System.currentTimeMillis();
        for (TradeService.Request request : plugin.trade().incomingFor(viewer.getUniqueId()).values()) {
            Placeholders ph = Placeholders.of("player", request.fromName(), "seconds", Math.max(0, (request.expiresAt() - now) / 1000));
            out.add(MenuItem.of(TradeMenus.head(template.item("request-item", ph), request.from()), MenuItem.clicks(click -> {
                if (click.isRight()) {
                    TradeMenus.report(plugin, click.player(), plugin.trade().deny(click.player(), request.from()));
                    refresh();
                } else {
                    TradeMenus.report(plugin, click.player(), plugin.trade().accept(click.player(), request.from()));
                }
            }, ClickType.RIGHT)));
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
