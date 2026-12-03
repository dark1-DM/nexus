package dev.nexus.economy;

import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.UUID;

/**
 * What /balance, /pay, /eco and the menus use. When NexusEconomy is the server's economy every operation goes
 * straight to the {@link Ledger} (atomic, logged once). When another economy plugin is in use, the same operations
 * go through NexusCore's economy service to that plugin, and NexusEconomy still records them in its history.
 */
public final class Bank {

    private final NexusEconomy plugin;

    public Bank(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    private Ledger ledger() {
        return plugin.ledger();
    }

    private EconomyService external() {
        return plugin.nexus().economy();
    }

    public boolean nexusActive() {
        return plugin.isNexusActive();
    }

    /** True when there is any economy to work with. */
    public boolean available() {
        return nexusActive() || external().isAvailable();
    }

    public String providerName() {
        return nexusActive() ? "NexusEconomy" : external().providerName();
    }

    public int decimals() {
        return nexusActive() ? ledger().decimals() : plugin.settings().format().decimals();
    }

    public long balance(UUID uuid) {
        if (nexusActive()) {
            return ledger().balance(uuid);
        }
        long units = Money.fromDouble(external().getBalance(Bukkit.getOfflinePlayer(uuid)), Money.SCALE);
        return Math.max(0, units);
    }

    public String format(long units) {
        return plugin.settings().format().format(units);
    }

    /** Pays {@code amount} (tax included) from one player to another. */
    public LedgerResult pay(UUID from, String fromName, UUID to, String toName, long amount, long tax) {
        Ledger.Cause cause = Ledger.Cause.actor(fromName);
        if (nexusActive()) {
            ledger().ensure(from, fromName);
            return ledger().transfer(from, to, toName, amount, tax, cause);
        }
        if (!external().isAvailable()) {
            return LedgerResult.fail(LedgerResult.Reason.NO_ECONOMY, amount, 0);
        }
        OfflinePlayer sender = Bukkit.getOfflinePlayer(from);
        OfflinePlayer receiver = Bukkit.getOfflinePlayer(to);
        double total = Money.toDouble(amount);
        if (!external().has(sender, total)) {
            return LedgerResult.fail(LedgerResult.Reason.INSUFFICIENT_FUNDS, amount, balance(from));
        }
        EconomyResult withdrawn = external().withdraw(sender, total);
        if (!withdrawn.success()) {
            return LedgerResult.fail(LedgerResult.Reason.PROVIDER_ERROR, amount, balance(from));
        }
        long received = amount - tax;
        EconomyResult deposited = external().deposit(receiver, Money.toDouble(received));
        if (!deposited.success()) {
            EconomyResult refund = external().deposit(sender, total);
            if (!refund.success()) {
                plugin.getLogger().severe("Refund of a failed payment from " + fromName + " to " + toName
                        + " failed: " + refund.error() + ". Amount: " + total);
            }
            return LedgerResult.fail(LedgerResult.Reason.PROVIDER_ERROR, amount, balance(from));
        }
        long senderAfter = balance(from);
        ledger().logExternal(from, fromName, TxType.PAY_SENT, -received, senderAfter, to, toName, cause);
        if (tax > 0) {
            ledger().logExternal(from, fromName, TxType.PAY_TAX, -tax, senderAfter, to, toName, cause);
        }
        ledger().logExternal(to, toName, TxType.PAY_RECEIVED, received, balance(to), from, fromName, cause);
        return LedgerResult.ok(amount, senderAfter);
    }

    public LedgerResult give(UUID uuid, String name, long amount, String actor) {
        if (nexusActive()) {
            return ledger().deposit(uuid, name, amount, TxType.ADMIN_GIVE, Ledger.Cause.actor(actor));
        }
        return externalChange(uuid, name, amount, TxType.ADMIN_GIVE, actor);
    }

    public LedgerResult take(UUID uuid, String name, long amount, String actor) {
        if (nexusActive()) {
            ledger().ensure(uuid, name);
            return ledger().withdraw(uuid, amount, TxType.ADMIN_TAKE, Ledger.Cause.actor(actor));
        }
        return externalChange(uuid, name, -amount, TxType.ADMIN_TAKE, actor);
    }

    public LedgerResult set(UUID uuid, String name, long amount, String actor) {
        if (nexusActive()) {
            return ledger().set(uuid, name, amount, TxType.ADMIN_SET, Ledger.Cause.actor(actor));
        }
        long delta = Money.round(amount, decimals()) - balance(uuid);
        if (delta == 0) {
            return LedgerResult.ok(amount, balance(uuid));
        }
        return externalChange(uuid, name, delta, TxType.ADMIN_SET, actor);
    }

    private LedgerResult externalChange(UUID uuid, String name, long delta, TxType type, String actor) {
        if (!external().isAvailable()) {
            return LedgerResult.fail(LedgerResult.Reason.NO_ECONOMY, Math.abs(delta), 0);
        }
        OfflinePlayer p = Bukkit.getOfflinePlayer(uuid);
        double value = Money.toDouble(Math.abs(delta));
        EconomyResult r = delta >= 0 ? external().deposit(p, value) : external().withdraw(p, value);
        if (!r.success()) {
            LedgerResult.Reason reason = "Insufficient funds".equals(r.error())
                    ? LedgerResult.Reason.INSUFFICIENT_FUNDS : LedgerResult.Reason.PROVIDER_ERROR;
            return LedgerResult.fail(reason, Math.abs(delta), balance(uuid));
        }
        long after = balance(uuid);
        ledger().logExternal(uuid, name, type, delta, after, null, null, Ledger.Cause.actor(actor));
        return LedgerResult.ok(Math.abs(delta), after);
    }
}
