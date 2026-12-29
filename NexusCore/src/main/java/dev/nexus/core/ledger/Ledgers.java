package dev.nexus.core.ledger;

import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The {@link LedgerService} plugins use. Delegates to a registered provider (NexusEconomy) and otherwise to a
 * compensating fallback over {@link EconomyService}. @since API 10
 */
public final class Ledgers implements LedgerService {

    private final EconomyService economy;
    private final dev.nexus.core.once.OnceGuard once;
    private volatile LedgerService provider;

    /** @param once shared exactly-once guard used for idempotency keys (null = keys are not enforced) */
    public Ledgers(EconomyService economy, dev.nexus.core.once.OnceGuard once) {
        this.economy = economy;
        this.once = once;
    }

    public void setProvider(LedgerService provider) {
        this.provider = provider;
    }

    public void clearProvider(LedgerService expected) {
        if (provider == expected) {
            provider = null;
        }
    }

    /**
     * Applies the legs once per key. The key is claimed in the shared database first, so it also holds across
     * restarts and servers; it is released again when the move fails so the caller can retry.
     * {@code replayed} true means an earlier call with this key succeeded or is still running.
     */
    @Override
    public Result apply(String key, String reason, List<Leg> legs) {
        if (legs == null || legs.isEmpty()) {
            return Result.failure("no legs");
        }
        // A move between accounts must reach every wallet exactly as written: rounding each leg on its own would create
        // or destroy money, and the caller's records would no longer match. Single deposits and charges may round.
        if (legs.size() > 1 && legs.stream().anyMatch(leg -> !economy.holds(leg.amount()))) {
            return Result.failure("the currency cannot hold one of these amounts exactly (see currency.decimals)");
        }
        boolean claimed = false;
        if (key != null && once != null) {
            try {
                if (!once.claim("ledger", key, reason == null ? "" : reason)) {
                    return new Result(true, null, true);
                }
                claimed = true;
            } catch (java.sql.SQLException e) {
                return Result.failure("could not check the idempotency key: " + e.getMessage());
            }
        }
        Result r;
        try {
            LedgerService p = provider;
            r = p != null ? p.apply(key, reason, legs) : compensating(legs);
        } catch (RuntimeException e) {
            r = Result.failure("ledger error: " + e.getMessage());
        }
        if (claimed && !r.ok()) {
            try {
                once.release("ledger", key);
            } catch (java.sql.SQLException ignored) {
                // the key stays claimed; the caller must use a new key
            }
        }
        return r;
    }

    private Result compensating(List<Leg> legs) {
        if (!economy.isAvailable()) {
            return Result.failure("no economy provider");
        }
        List<Leg> done = new ArrayList<>();
        // withdrawals first so a shortage fails before anyone is paid
        List<Leg> ordered = new ArrayList<>(legs);
        ordered.sort((a, b) -> Double.compare(a.amount(), b.amount()));
        for (Leg leg : ordered) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(leg.account());
            EconomyResult r = leg.amount() < 0 ? economy.withdraw(op, -leg.amount()) : economy.deposit(op, leg.amount());
            if (!r.success()) {
                for (Leg d : done) {
                    OfflinePlayer back = Bukkit.getOfflinePlayer(d.account());
                    if (d.amount() < 0) {
                        economy.deposit(back, -d.amount());
                    } else {
                        economy.withdraw(back, d.amount());
                    }
                }
                return Result.failure(r.error() == null ? "leg failed" : r.error());
            }
            done.add(leg);
        }
        return Result.success();
    }

    @Override
    public void sync() {
        LedgerService p = provider;
        if (p != null) {
            p.sync();
        }
    }

    @Override
    public Boolean applied(String key) {
        LedgerService p = provider;
        return p == null ? null : p.applied(key);
    }

    @Override
    public boolean atomic() {
        LedgerService p = provider;
        return p != null && p.atomic();
    }

    @Override
    public String name() {
        LedgerService p = provider;
        return p == null ? "compensating-fallback" : p.name();
    }
}
