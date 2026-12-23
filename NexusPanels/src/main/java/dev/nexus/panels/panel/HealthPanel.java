package dev.nexus.panels.panel;

import dev.nexus.analytics.Report;
import dev.nexus.core.message.Placeholders;
import dev.nexus.panels.Bars;
import dev.nexus.panels.Durations;
import dev.nexus.panels.HealthSource;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * TPS, tick time, memory, players, world load and plugin errors on one page, plus the week's player numbers when
 * NexusAnalytics runs. The detail pages stay in NexusPluginManager (performance and errors), one click away.
 */
public final class HealthPanel extends PanelMenu {

    private volatile Report week;

    public HealthPanel(NexusPanels plugin) {
        super(plugin, "health", null);
    }

    @Override
    protected void onOpen(Player player) {
        super.onOpen(player);
        if (Bukkit.getPluginManager().isPluginEnabled("NexusAnalytics")) {
            HealthSource.week().thenAccept(report -> {
                week = report;
                refreshLater();
            });
        }
    }

    static String tpsColor(double tps) {
        return Double.isNaN(tps) ? "<gray>" : tps >= 19 ? "<#5CE1A0>" : tps >= 15 ? "<#FFB84D>" : "<#FF5C5C>";
    }

    private static String number(double v, String pattern) {
        return Double.isNaN(v) ? "-" : String.format(Locale.ROOT, pattern, v);
    }

    @Override
    protected NexusPanels.Kind kind() {
        return NexusPanels.Kind.HEALTH;
    }

    @Override
    protected Placeholders values() {
        HealthSource.Health h = HealthSource.read();
        double memory = h.maxMb() <= 0 ? 0 : (double) h.usedMb() / h.maxMb();
        Placeholders ph = Placeholders.create()
                .parsed("tps", tpsColor(h.tps1()) + number(Math.min(20, h.tps1()), "%.1f"))
                .add("tps5", number(Math.min(20, h.tps5()), "%.1f"))
                .add("tps15", number(Math.min(20, h.tps15()), "%.1f"))
                .add("mspt", number(h.mspt(), "%.1f"))
                .add("used", h.usedMb()).add("max", h.maxMb())
                .add("membar", Bars.bar(memory, 20))
                .add("mempercent", Math.round(memory * 100))
                .add("uptime", h.uptimeSeconds() < 0 ? "-" : Durations.compact(h.uptimeSeconds()))
                .add("online", h.online())
                .add("chunks", h.chunks() < 0 ? "-" : String.valueOf(h.chunks()))
                .add("entities", h.entities() < 0 ? "-" : String.valueOf(h.entities()))
                .add("modules", plugin.nexus().modules().all().size());
        if (h.errorGroups() < 0) {
            ph.add("errors", "-").add("errorcount", "-").add("worst", "-");
        } else {
            ph.parsed("errors", (h.errorGroups() == 0 ? "<#5CE1A0>" : "<#FF5C5C>") + h.errorGroups())
                    .add("errorcount", h.errorCount()).add("worst", h.worstPlugin().isEmpty() ? "-" : h.worstPlugin());
        }
        Report r = week;
        if (r == null) {
            ph.add("peak", "-").add("fresh", "-").add("active", "-").add("sparkactive", "-").add("session", "-");
        } else {
            long[] active = r.daily().stream().mapToLong(Report.Day::active).toArray();
            ph.add("peak", r.peakOnline()).add("fresh", r.newPlayers()).add("active", r.uniquePlayers())
                    .add("sparkactive", Bars.spark(active)).add("session", Durations.compact(r.avgSessionMs() / 1000));
        }
        return ph;
    }
}
