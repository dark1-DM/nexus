package dev.nexus.core.economy;

import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Currencies by id (API 8). {@code money} is the main economy ({@link EconomyService}); others are added by plugins
 * and removed again when they disable ({@link #unregisterAll(Plugin)}).
 */
public final class CurrencyRegistry {

    public static final String MONEY = "money";

    private record Entry(Plugin owner, Currency currency) {
    }

    private final Map<String, Entry> currencies = new ConcurrentHashMap<>();
    private final Currency money;

    CurrencyRegistry(EconomyService economy) {
        this.money = new Currency() {
            @Override
            public String id() {
                return MONEY;
            }

            @Override
            public String displayName() {
                return "Money";
            }

            @Override
            public double balance(OfflinePlayer player) {
                return economy.getBalance(player);
            }

            @Override
            public boolean has(OfflinePlayer player, double amount) {
                return economy.has(player, amount);
            }

            @Override
            public EconomyResult withdraw(OfflinePlayer player, double amount) {
                return economy.withdraw(player, amount);
            }

            @Override
            public EconomyResult deposit(OfflinePlayer player, double amount) {
                return economy.deposit(player, amount);
            }

            @Override
            public String format(double amount) {
                return economy.format(amount);
            }

            @Override
            public boolean isAvailable() {
                return economy.isAvailable();
            }
        };
    }

    /** Adds (or replaces) a currency. Its id must not be {@code money}. */
    public void register(Plugin owner, Currency currency) {
        String id = currency.id().toLowerCase(Locale.ROOT);
        if (id.equals(MONEY)) {
            throw new IllegalArgumentException("'money' is the main economy and can't be replaced");
        }
        currencies.put(id, new Entry(owner, currency));
    }

    public void unregister(String id) {
        currencies.remove(id.toLowerCase(Locale.ROOT));
    }

    public void unregisterAll(Plugin owner) {
        currencies.values().removeIf(e -> e.owner() == owner);
    }

    /** The currency with this id ({@code money} or null/blank = the main economy). */
    public Optional<Currency> get(String id) {
        if (id == null || id.isBlank() || id.equalsIgnoreCase(MONEY)) {
            return Optional.of(money);
        }
        Entry e = currencies.get(id.toLowerCase(Locale.ROOT));
        return e == null ? Optional.empty() : Optional.of(e.currency());
    }

    public Currency money() {
        return money;
    }

    /** Money first, then the registered currencies by id. */
    public List<Currency> all() {
        List<Currency> out = new ArrayList<>();
        out.add(money);
        currencies.keySet().stream().sorted().forEach(id -> out.add(currencies.get(id).currency()));
        return out;
    }
}
