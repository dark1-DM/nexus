package dev.nexus.analytics.menu;

import dev.nexus.analytics.Format;
import dev.nexus.analytics.NexusAnalytics;
import dev.nexus.analytics.Report;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One screen of numbers for the last 1, 7 or 30 days. */
public final class AnalyticsMenu extends Menu {

    private final NexusAnalytics plugin;
    private final MenuTemplate template;
    private final int days;
    private volatile Report report;

    public AnalyticsMenu(NexusAnalytics plugin, int days) {
        this(plugin, days, MenuTemplate.from(plugin.menus().getSection("dashboard")));
    }

    private AnalyticsMenu(NexusAnalytics plugin, int days, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().add("days", days)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.days = days;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().report(days).thenAccept(r -> {
            report = r;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    public boolean loaded() {
        return report != null;
    }

    @Override
    protected void render() {
        Report r = report;
        Placeholders ph = Placeholders.create().add("days", days);
        if (r == null) {
            ph.add("unique", "...").add("new", "...").add("peak", "...").add("sessions", "...").add("avg", "...").add("total", "...")
                    .add("d1", "...").add("d7", "...").add("tps", "...").add("daily", "").add("counters", "");
        } else {
            ph.add("unique", r.uniquePlayers()).add("new", r.newPlayers()).add("peak", r.peakOnline()).add("sessions", r.sessions())
                    .add("avg", Format.duration(r.avgSessionMs())).add("total", Format.duration(r.totalPlaytimeMs()))
                    .add("d1", Format.percent(r.retentionDay1())).add("d7", Format.percent(r.retentionDay7())).add("tps", Format.tps(r.avgTps()))
                    .add("daily", "").add("counters", "");
        }
        template.apply(this, ph, Map.of(
                "day", click -> new AnalyticsMenu(plugin, 1).open(click.player()),
                "week", click -> new AnalyticsMenu(plugin, 7).open(click.player()),
                "month", click -> new AnalyticsMenu(plugin, 30).open(click.player())));
        if (r != null) {
            List<String> daily = new ArrayList<>();
            r.daily().stream().skip(Math.max(0, r.daily().size() - 7)).forEach(d ->
                    daily.add("<gray>" + d.date().getMonthValue() + "-" + d.date().getDayOfMonth() + ": <white>" + d.active() + " <dark_gray>(" + d.fresh() + " new)"));
            List<String> counters = new ArrayList<>();
            r.counters().entrySet().stream().limit(6).forEach(e -> counters.add("<gray>" + e.getKey() + ": <white>" + e.getValue()));
            appendLore('d', daily);
            appendLore('c', counters);
        }
    }

    /** Replaces the single placeholder line of the item behind {@code symbol} by one lore line per entry. */
    private void appendLore(char symbol, List<String> lines) {
        for (int slot : template.slots(symbol)) {
            ItemStack stack = getInventory().getItem(slot);
            if (stack == null || stack.getItemMeta() == null) {
                continue;
            }
            var meta = stack.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
            for (String line : lines) {
                lore.add(dev.nexus.core.message.TextFormatter.parse(line));
            }
            if (lines.isEmpty()) {
                lore.add(dev.nexus.core.message.TextFormatter.parse("<gray>nothing yet"));
            }
            meta.lore(lore);
            stack.setItemMeta(meta);
            set(slot, stack, null);
        }
    }
}
