package dev.nexus.core.ledger;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import org.bukkit.Bukkit;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * Prepares accounts that hold plugin money (bank vault, escrow, treasury). An economy may give a new account a starting balance, and
 * a balance read of an account that does not exist yet can show that balance or none at all, so the balance is no test for "empty".
 * The account is cleaned once and the fact is stored in the shared once-guard; later starts, on this or another server, skip it.
 *
 * @since API 10
 */
public final class SystemAccounts {

    private SystemAccounts() {
    }

    /**
     * Makes sure {@code account} starts at zero. Blocking. Returns true when the account is ready to use, false when the economy is
     * not available yet or the cleanup failed (call again later; nothing is lost by repeating).
     *
     * @param scope guard scope, normally the plugin's own scope
     * @param key   guard key, one per account
     */
    public static boolean provision(NexusAPI nexus, UUID account, String scope, String key, String reason) throws SQLException {
        if (!nexus.economy().isAvailable()) {
            return false;
        }
        if (nexus.once().isClaimed(scope, key)) {
            return true;
        }
        if (!nexus.ledger().apply(null, reason, List.of(new Leg(account, 0.01))).ok()) {
            return false;
        }
        sync(nexus);
        double now = nexus.economy().getBalance(Bukkit.getOfflinePlayer(account));
        if (now > 0 && !nexus.ledger().apply(null, reason, List.of(new Leg(account, -now))).ok()) {
            return false;
        }
        sync(nexus);
        nexus.once().claim(scope, key, scope);
        return true;
    }

    /** Reports an unsaved ledger the way callers already handle storage failures; the guard stays unclaimed. */
    private static void sync(NexusAPI nexus) throws SQLException {
        try {
            nexus.ledger().sync();
        } catch (IllegalStateException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }
}
