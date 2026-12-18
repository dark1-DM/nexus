package dev.nexus.store;

import dev.nexus.core.economy.Currency;
import dev.nexus.core.economy.EconomyResult;
import org.bukkit.OfflinePlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** In-memory currency standing in for NexusEconomy's coins. */
final class TestCoins implements Currency {

    final Map<UUID, Double> balances = new HashMap<>();
    boolean available = true;

    @Override
    public String id() {
        return "coins";
    }

    @Override
    public String displayName() {
        return "Coins";
    }

    @Override
    public double balance(OfflinePlayer player) {
        return balances.getOrDefault(player.getUniqueId(), 0.0);
    }

    @Override
    public EconomyResult withdraw(OfflinePlayer player, double amount) {
        if (balance(player) < amount) {
            return EconomyResult.fail(amount, balance(player), "not enough");
        }
        balances.merge(player.getUniqueId(), -amount, Double::sum);
        return EconomyResult.ok(amount, balance(player));
    }

    @Override
    public EconomyResult deposit(OfflinePlayer player, double amount) {
        balances.merge(player.getUniqueId(), amount, Double::sum);
        return EconomyResult.ok(amount, balance(player));
    }

    @Override
    public String format(double amount) {
        return (long) amount + " coins";
    }

    @Override
    public boolean isAvailable() {
        return available;
    }
}
