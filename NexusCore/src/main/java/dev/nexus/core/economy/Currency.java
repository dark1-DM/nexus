package dev.nexus.core.economy;

import org.bukkit.OfflinePlayer;

/**
 * A currency other plugins can price things in (API 8, Stage 5). The server's main money is always registered as
 * {@link CurrencyRegistry#MONEY} and goes through {@link EconomyService}; plugins (NexusEconomy's extra currencies,
 * a gems or tokens plugin, ...) register more with {@link CurrencyRegistry#register(Currency)}.
 * Implementations must be safe to call from any thread.
 */
public interface Currency {

    /** Lower-case id used in configs and commands, e.g. {@code gems}. */
    String id();

    /** Name shown to players (MiniMessage allowed). */
    String displayName();

    double balance(OfflinePlayer player);

    default boolean has(OfflinePlayer player, double amount) {
        return balance(player) >= amount;
    }

    EconomyResult withdraw(OfflinePlayer player, double amount);

    EconomyResult deposit(OfflinePlayer player, double amount);

    String format(double amount);

    /** False while the currency can't be used (e.g. its plugin is reloading). */
    default boolean isAvailable() {
        return true;
    }
}
