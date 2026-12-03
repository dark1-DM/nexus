package dev.nexus.economy;

import dev.nexus.core.economy.EconomyProvider;
import dev.nexus.core.economy.EconomyResult;
import org.bukkit.OfflinePlayer;

/**
 * NexusEconomy as NexusCore's economy back-end when Vault isn't installed, so every Nexus plugin (shop, auction,
 * kits...) still has money without any other plugin.
 */
final class LedgerProvider implements EconomyProvider {

    private final NexusEconomy plugin;

    LedgerProvider(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "NexusEconomy";
    }

    @Override
    public boolean isEnabled() {
        return plugin.isEnabled();
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        return Money.toDouble(plugin.ledger().balance(player.getUniqueId()));
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        long units = Money.fromDouble(amount, plugin.ledger().decimals());
        return units >= 0 && plugin.ledger().balance(player.getUniqueId()) >= units;
    }

    @Override
    public EconomyResult withdraw(OfflinePlayer player, double amount) {
        long units = Money.fromDouble(amount, plugin.ledger().decimals());
        return result(plugin.ledger().withdraw(player.getUniqueId(), units, TxType.WITHDRAW,
                Ledger.Cause.source(Ledger.callerPlugin(plugin))));
    }

    @Override
    public EconomyResult deposit(OfflinePlayer player, double amount) {
        long units = Money.fromDouble(amount, plugin.ledger().decimals());
        return result(plugin.ledger().deposit(player.getUniqueId(), player.getName(), units, TxType.DEPOSIT,
                Ledger.Cause.source(Ledger.callerPlugin(plugin))));
    }

    @Override
    public String format(double amount) {
        return plugin.settings().format().format(amount);
    }

    @Override
    public int fractionalDigits() {
        return plugin.ledger().decimals();
    }

    private static EconomyResult result(LedgerResult r) {
        double amount = Money.toDouble(r.amount());
        double balance = Money.toDouble(r.balance());
        if (r.success()) {
            return new EconomyResult(true, amount, balance, "");
        }
        return EconomyResult.fail(amount, balance, switch (r.reason()) {
            case INSUFFICIENT_FUNDS -> "Insufficient funds";
            case MAX_BALANCE -> "Balance limit reached";
            case NO_ACCOUNT -> "No account";
            default -> "Invalid amount";
        });
    }
}
