package dev.nexus.core.economy;

import org.bukkit.OfflinePlayer;

/**
 * Back-end used by {@link EconomyService}. NexusCore supplies a Vault implementation;
 * other back-ends can be plugged in with {@link EconomyService#setProvider(EconomyProvider)}.
 */
public interface EconomyProvider {

    String name();

    boolean isEnabled();

    double getBalance(OfflinePlayer player);

    boolean has(OfflinePlayer player, double amount);

    EconomyResult withdraw(OfflinePlayer player, double amount);

    EconomyResult deposit(OfflinePlayer player, double amount);

    String format(double amount);

    /** Decimal places amounts are rounded to before they reach this provider. */
    default int fractionalDigits() {
        return 2;
    }
}
