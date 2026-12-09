package dev.nexus.trade.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.trade.NexusTrade;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** The trade start menu: ask someone, answer requests, history and the "accept requests" switch. */
public final class StartMenu extends Menu {

    private final NexusTrade plugin;
    private final MenuTemplate template;

    public StartMenu(NexusTrade plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("start")));
    }

    private StartMenu(NexusTrade plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer == null) {
            return;
        }
        var trade = plugin.trade();
        boolean off = trade.requestsDisabled(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("requests", trade.incomingFor(viewer.getUniqueId()).size())
                .add("state", plugin.messages().text(off ? "menus.start.state-off" : "menus.start.state-on", off ? "off" : "on", viewer))
                .add("completed", trade.completedCount());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("ask", click -> new PickerMenu(plugin).parent(this).open(click.player()));
        actions.put("requests", click -> new RequestsMenu(plugin).parent(this).open(click.player()));
        actions.put("history", click -> new HistoryMenu(plugin, click.player().getUniqueId(), click.player().getName()).parent(this).open(click.player()));
        actions.put("toggle", click -> {
            trade.setRequestsDisabled(click.player().getUniqueId(), !trade.requestsDisabled(click.player().getUniqueId()));
            plugin.nexus().sounds().play(click.player(), "click");
            refresh();
        });
        actions.put("withdraw", click -> {
            TradeMenus.report(plugin, click.player(), trade.withdrawRequest(click.player()));
            refresh();
        });
        template.apply(this, ph, actions);
        if (!plugin.nexus().permissions().has(viewer, "nexustrade.use")) {
            template.slots('n').forEach(slot -> set(slot, (dev.nexus.menus.MenuItem) null));
        }
    }

}
