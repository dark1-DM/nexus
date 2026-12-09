package dev.nexus.trade.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeResult;
import dev.nexus.trade.TradeSession;
import dev.nexus.trade.TradeSide;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The trade window. Your offer is on the left, the other player's on the right. Put items on offer by clicking them in
 * your own inventory (left: the whole stack, right: one more), click an offered item to take it back. Nothing leaves
 * anyone's inventory until the trade completes.
 */
public final class TradeMenu extends Menu {

    private final NexusTrade plugin;
    private final MenuTemplate template;
    private final TradeSession session;
    private final UUID viewerId;

    public TradeMenu(NexusTrade plugin, TradeSession session, UUID viewerId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("trade")), session, viewerId);
    }

    private TradeMenu(NexusTrade plugin, MenuTemplate template, TradeSession session, UUID viewerId) {
        super(plugin, template.title(Placeholders.of("player", session.other(viewerId).name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.session = session;
        this.viewerId = viewerId;
        template.configure(this);
        bedrockForm(false); // items are put on offer by clicking the own inventory, which a form can't do
    }

    public TradeSession session() {
        return session;
    }

    @Override
    protected void onClose(Player player) {
        plugin.trade().menuClosed(player, session);
    }

    private Placeholders placeholders(Player viewer, TradeSide mine, TradeSide theirs) {
        var eco = plugin.nexus().economy();
        String status;
        if (session.countdown() > 0) {
            status = plugin.messages().text("menus.trade.status.countdown", "Trading in <seconds>...", viewer).replace("<seconds>", String.valueOf(session.countdown()));
        } else if (mine.ready()) {
            status = plugin.messages().text("menus.trade.status.waiting", "Waiting for <player>", viewer).replace("<player>", theirs.name());
        } else if (theirs.ready()) {
            status = plugin.messages().text("menus.trade.status.partner-ready", "<player> accepted", viewer).replace("<player>", theirs.name());
        } else {
            status = plugin.messages().text("menus.trade.status.open", "Make your offer", viewer);
        }
        double tax = plugin.trade().settings().taxPercent();
        double fee = plugin.nexus().permissions().has(viewer, "nexustrade.bypass.fee") ? 0 : plugin.trade().settings().fee();
        return Placeholders.create().add("player", theirs.name()).parsed("status", status).add("seconds", session.countdown())
                .add("money_mine", eco.isAvailable() ? eco.format(mine.money()) : String.valueOf(mine.money()))
                .add("money_theirs", eco.isAvailable() ? eco.format(theirs.money()) : String.valueOf(theirs.money()))
                .add("items_mine", mine.items().size()).add("items_theirs", theirs.items().size())
                .add("max_items", plugin.trade().settings().maxItems())
                .add("tax", tax).add("fee", eco.isAvailable() ? eco.format(fee) : String.valueOf(fee));
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer == null || !session.isOpen()) {
            return;
        }
        TradeSide mine = session.side(viewerId);
        TradeSide theirs = session.other(viewerId);
        Placeholders ph = placeholders(viewer, mine, theirs);
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("money", click -> askMoney(click.player(), mine));
        actions.put("cancel", click -> plugin.trade().cancel(click.player(), "trade.cancelled-by"));
        template.apply(this, ph, actions);
        // Your offer.
        List<Integer> mySlots = template.slots('m');
        int index = 0;
        for (Map.Entry<Integer, ItemStack> entry : mine.items().entrySet()) {
            if (index >= mySlots.size()) {
                break;
            }
            int invSlot = entry.getKey();
            ItemStack shown = ItemBuilder.from(entry.getValue().clone()).addLore(
                    List.of(plugin.messages().text("menus.trade.take-back-hint", "<#FF5C7A>Click to take back", viewer)), Placeholders.create()).build();
            set(mySlots.get(index++), MenuItem.of(shown, click ->
                    TradeMenus.report(plugin, click.player(), plugin.trade().withdrawItem(click.player(), invSlot, click.isRight()))));
        }
        // Their offer (display only).
        List<Integer> theirSlots = template.slots('t');
        index = 0;
        for (ItemStack stack : theirs.items().values()) {
            if (index >= theirSlots.size()) {
                break;
            }
            set(theirSlots.get(index++), MenuItem.display(stack.clone()));
        }
        for (int slot : template.slots('r')) {
            set(slot, MenuItem.of(template.item(mine.ready() ? "ready-on-item" : "ready-off-item", ph), click -> {
                TradeResult result = plugin.trade().toggleReady(click.player());
                TradeMenus.report(plugin, click.player(), result);
            }));
        }
        for (int slot : template.slots('o')) {
            set(slot, MenuItem.display(template.item(theirs.ready() ? "partner-ready-item" : "partner-waiting-item", ph)));
        }
        if (!plugin.trade().settings().allowMoney() || !plugin.nexus().permissions().has(viewer, "nexustrade.money")) {
            template.slots('$').forEach(slot -> set(slot, (MenuItem) null));
            template.slots('y').forEach(slot -> set(slot, (MenuItem) null));
        }
    }

    @Override
    protected void onBottomClick(MenuClick click) {
        TradeMenus.report(plugin, click.player(), plugin.trade().offerItem(click.player(), click.slot(), click.isRight()));
    }

    private void askMoney(Player player, TradeSide mine) {
        mine.typingFlag(true);
        TradeMenus.prompt(plugin, player, "menus.trade.prompt-money", "<gray>Type the amount of money to offer, 0 for none (or <white>cancel</white>).", input -> {
            mine.typingFlag(false);
            if (!session.isOpen()) {
                return;
            }
            if (input.isPresent()) {
                try {
                    double amount = Double.parseDouble(input.get().strip().replace(',', '.'));
                    TradeMenus.report(plugin, player, plugin.trade().setMoney(player, amount));
                } catch (NumberFormatException e) {
                    TradeMenus.report(plugin, player, TradeResult.BAD_MONEY);
                }
            }
            TradeMenus.open(plugin, session, player);
        });
    }
}
