package dev.nexus.leaderboards;

import dev.nexus.core.economy.EconomyProvider;
import dev.nexus.core.economy.EconomyResult;
import org.bukkit.OfflinePlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** In-memory economy standing in for Vault in tests. */
final class TestEconomy implements EconomyProvider {

    final Map<UUID, Double> balances = new HashMap<>();
    UUID failDepositsFor;

    @Override
    public String name() {
        return "TestEconomy";
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        return balances.getOrDefault(player.getUniqueId(), 0.0);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return getBalance(player) >= amount;
    }

    @Override
    public EconomyResult withdraw(OfflinePlayer player, double amount) {
        if (!has(player, amount)) {
            return EconomyResult.fail(amount, getBalance(player), "Insufficient funds");
        }
        balances.put(player.getUniqueId(), getBalance(player) - amount);
        return EconomyResult.ok(amount, getBalance(player));
    }

    @Override
    public EconomyResult deposit(OfflinePlayer player, double amount) {
        if (player.getUniqueId().equals(failDepositsFor)) {
            return EconomyResult.fail(amount, getBalance(player), "Deposit refused");
        }
        balances.put(player.getUniqueId(), getBalance(player) + amount);
        return EconomyResult.ok(amount, getBalance(player));
    }

    @Override
    public String format(double amount) {
        return String.format(java.util.Locale.ROOT, "$%,.2f", amount);
    }
}
