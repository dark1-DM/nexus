package dev.nexus.economy;

import dev.nexus.core.ledger.LedgerService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.ArrayList;
import java.util.List;

/** NexusEconomy's all-or-nothing implementation of Core's {@link LedgerService} (checked and applied under one lock). */
final class AtomicLedger implements LedgerService {

    private final NexusEconomy plugin;

    AtomicLedger(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    @Override
    public Result apply(String key, String reason, List<Leg> legs) {
        Ledger ledger = plugin.ledger();
        List<Ledger.Leg> mapped = new ArrayList<>();
        for (Leg leg : legs) {
            OfflinePlayer p = Bukkit.getOfflinePlayer(leg.account());
            mapped.add(new Ledger.Leg(leg.account(), p.getName(), Money.fromDouble(leg.amount(), ledger.decimals())));
        }
        String note = key == null ? reason : "[" + key + "] " + (reason == null ? "" : reason);
        LedgerResult r = ledger.applyAll(mapped, new Ledger.Cause(null, Ledger.callerPlugin(plugin), note));
        if (r.success()) {
            return Result.success();
        }
        return Result.failure(switch (r.reason()) {
            case INSUFFICIENT_FUNDS -> "Insufficient funds";
            case MAX_BALANCE -> "Balance limit reached";
            case NO_ACCOUNT -> "No account";
            default -> "Invalid amount";
        });
    }

    @Override
    public void sync() {
        if (!plugin.ledger().save()) {
            throw new IllegalStateException("The balance changes could not be saved; they are still waiting to be written.");
        }
    }

    @Override
    public Boolean applied(String key) {
        if (key == null || !key.matches("[A-Za-z0-9:_.-]{1,100}")) {
            return null;
        }
        if (!plugin.ledger().save()) {
            return null; // the move may still be waiting to be written: neither yes nor no would be true
        }
        try {
            return plugin.repository().noteExists("[" + key + "]");
        } catch (java.sql.SQLException e) {
            return null;
        }
    }

    @Override
    public boolean atomic() {
        return true;
    }

    @Override
    public String name() {
        return "NexusEconomy";
    }
}
