package dev.nexus.trade.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeRepository;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** The last trades of a player (their own, or another player's for staff). Click a trade to hear it in chat. */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusTrade plugin;
    private final MenuTemplate template;
    private final UUID subject;
    private final String subjectName;
    private List<TradeRepository.Entry> entries = List.of();

    public HistoryMenu(NexusTrade plugin, UUID subject, String subjectName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("history")), subject, subjectName);
    }

    private HistoryMenu(NexusTrade plugin, MenuTemplate template, UUID subject, String subjectName) {
        super(plugin, template.title(Placeholders.of("player", subjectName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.subject = subject;
        this.subjectName = subjectName;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.trade().repository().history(subject, 100).thenAccept(list -> TradeMenus.onMain(plugin, () -> {
            entries = list;
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        }));
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        var eco = plugin.nexus().economy();
        for (TradeRepository.Entry e : entries) {
            boolean iAmA = e.a().equals(subject);
            String partner = iAmA ? e.bName() : e.aName();
            String gave = iAmA ? e.aItems() : e.bItems();
            String got = iAmA ? e.bItems() : e.aItems();
            double gaveMoney = iAmA ? e.aMoney() : e.bMoney();
            double gotMoney = iAmA ? e.bMoney() : e.aMoney();
            Placeholders ph = Placeholders.create().add("player", partner).add("date", fmt.format(new Date(e.at())))
                    .add("id", e.id())
                    .add("gave_money", eco.isAvailable() ? eco.format(gaveMoney) : String.valueOf(gaveMoney))
                    .add("got_money", eco.isAvailable() ? eco.format(gotMoney) : String.valueOf(gotMoney));
            ItemBuilder b = ItemBuilder.from(template.item("trade-item", ph));
            for (String line : wrapped("gave", gave)) {
                b.addLore(List.of("<dark_gray>▏ <gray><line>"), Placeholders.of("line", line));
            }
            for (String line : wrapped("got", got)) {
                b.addLore(List.of("<dark_gray>▏ <gray><line>"), Placeholders.of("line", line));
            }
            out.add(MenuItem.display(b.build()));
        }
        return out;
    }

    private List<String> wrapped(String label, String items) {
        List<String> lines = new ArrayList<>();
        String text = plugin.messages().text("menus.history." + label, label.equals("gave") ? "You gave:" : "You got:", null) + " " + items;
        for (String part : text.split("(?<=\\G.{34})")) {
            lines.add(part);
        }
        return lines;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("player", subjectName), Map.of());
    }
}
