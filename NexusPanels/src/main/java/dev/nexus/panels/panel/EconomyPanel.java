package dev.nexus.panels.panel;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.panels.Bars;
import dev.nexus.panels.EconomySource;
import dev.nexus.panels.FlowSummary;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;
import org.bukkit.entity.Player;

import java.util.Iterator;
import java.util.Map;

/**
 * Money in circulation, the richest players, and where money entered and left the economy over the last days (from the
 * transaction history; payments between players are not counted because they only move money).
 */
public final class EconomyPanel extends PanelMenu {

    private static final int LINES = 3;

    private final int days;
    private volatile FlowSummary flows;

    public EconomyPanel(NexusPanels plugin) {
        super(plugin, "economy", Placeholders.of("days", Math.max(1, plugin.settingsFile().getInt("economy-days", 7))));
        this.days = Math.max(1, plugin.settingsFile().getInt("economy-days", 7));
    }

    @Override
    protected void onOpen(Player player) {
        super.onOpen(player);
        EconomySource.flows(days).thenAccept(summary -> {
            flows = summary;
            refreshLater();
        });
    }

    @Override
    protected NexusPanels.Kind kind() {
        return NexusPanels.Kind.ECONOMY;
    }

    @Override
    protected Placeholders values() {
        EconomySource.Totals totals = EconomySource.totals(5);
        Placeholders ph = Placeholders.create().add("days", days)
                .add("total", EconomySource.format(totals.total()))
                .add("accounts", totals.accounts())
                .add("average", totals.accounts() == 0 ? "-" : EconomySource.format(totals.total() / totals.accounts()));
        for (int i = 0; i < 5; i++) {
            ph.add("top" + (i + 1), i < totals.top().size() ? totals.top().get(i).name() + " · " + totals.top().get(i).balance() : "-");
        }
        FlowSummary f = flows;
        if (f == null) {
            ph.add("in", "…").add("out", "…").add("net", "…").add("sparkin", "…").add("sparkout", "…");
            lines(ph, "source", Map.of());
            lines(ph, "sink", Map.of());
        } else {
            long net = f.totalIn() - f.totalOut();
            ph.add("in", EconomySource.format(f.totalIn())).add("out", EconomySource.format(f.totalOut()))
                    .add("net", (net > 0 ? "+" : net < 0 ? "-" : "") + EconomySource.format(Math.abs(net)))
                    .add("sparkin", Bars.spark(f.in())).add("sparkout", Bars.spark(f.out()));
            lines(ph, "source", f.sources());
            lines(ph, "sink", f.sinks());
        }
        return ph;
    }

    private static void lines(Placeholders ph, String prefix, Map<String, Long> map) {
        Iterator<Map.Entry<String, Long>> it = map.entrySet().iterator();
        for (int i = 1; i <= LINES; i++) {
            if (it.hasNext()) {
                Map.Entry<String, Long> e = it.next();
                ph.add(prefix + i, e.getKey() + " · " + EconomySource.format(e.getValue()));
            } else {
                ph.add(prefix + i, i == 1 ? "-" : "");
            }
        }
    }

    /** Keeps the import used when a template asks for a bar of the in/out ratio. */
    @Override
    protected void renderExtra() {
        FlowSummary f = flows;
        for (int slot : template.slots('r')) {
            double in = f == null ? 0 : f.totalIn();
            double out = f == null ? 0 : f.totalOut();
            double fraction = in + out == 0 ? 0.5 : in / (in + out);
            ItemBuilder item = template.itemBuilder("items.r", values());
            set(slot, item.lore(template.lines("items.r.lore"), values().add("balance", Bars.bar(fraction, 20))).build());
        }
    }
}
