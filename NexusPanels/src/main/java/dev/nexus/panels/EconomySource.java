package dev.nexus.panels;

import dev.nexus.economy.Account;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.Bukkit;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** The one place that touches NexusEconomy's internals; only loaded when that plugin runs. */
public final class EconomySource {

    /** A snapshot of the numbers that are already in memory. */
    public record Totals(long total, int accounts, List<Row> top, String symbol) {
    }

    public record Row(String name, String balance) {
    }

    private EconomySource() {
    }

    private static NexusEconomy plugin() {
        return Bukkit.getPluginManager().getPlugin("NexusEconomy") instanceof NexusEconomy e && e.ledger() != null ? e : null;
    }

    public static boolean ready() {
        return plugin() != null;
    }

    public static String format(long units) {
        NexusEconomy e = plugin();
        return e == null ? String.valueOf(units) : e.settings().format().format(units);
    }

    public static Totals totals(int top) {
        NexusEconomy e = plugin();
        if (e == null) {
            return new Totals(0, 0, List.of(), "");
        }
        List<Account> accounts = e.ledger().top();
        List<Row> rows = accounts.stream().limit(top).map(a -> new Row(a.name(), e.settings().format().format(a.balance()))).toList();
        return new Totals(e.ledger().totalMoney(), e.ledger().accountCount(), rows, e.settings().format().symbol());
    }

    /** Flow rows of the last {@code days} days, grouped by day, kind and source. */
    public static CompletableFuture<FlowSummary> flows(int days) {
        NexusEconomy e = plugin();
        if (e == null || e.repository() == null) {
            return CompletableFuture.completedFuture(FlowSummary.of(List.of(), 0, days));
        }
        long today = System.currentTimeMillis() / 86_400_000L;
        long first = today - days + 1;
        return e.repository().flows(first * 86_400_000L).thenApply(rows -> FlowSummary.of(rows, first, days));
    }
}
