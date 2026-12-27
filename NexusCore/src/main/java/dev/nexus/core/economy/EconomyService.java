package dev.nexus.core.economy;

import dev.nexus.core.util.NexusLogger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Objects;

/**
 * Economy access for all Nexus plugins. Every method is safe to call when no economy is installed:
 * reads return 0 and transactions fail with a clear reason.
 * <p>
 * Call from the main server thread; most Vault economy plugins are not thread-safe.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class EconomyService {

    private final NexusLogger logger;
    private volatile EconomyProvider provider;
    private volatile boolean manualProvider;
    private volatile DecimalFormat fallbackFormat;
    private volatile String currencySymbol = "$";
    private volatile boolean useProviderFormat = true;
    private final CurrencyRegistry currencies = new CurrencyRegistry(this);

    public EconomyService(NexusLogger logger) {
        this.logger = logger;
        configure("#,##0.00", "$", true);
    }

    /** Updates formatting used when the economy plugin's own format is disabled or unavailable. */
    public void configure(String pattern, String symbol, boolean useProviderFormat) {
        DecimalFormat format;
        try {
            format = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US));
        } catch (IllegalArgumentException e) {
            logger.warn("Invalid economy.format pattern '" + pattern + "', using #,##0.00");
            format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        }
        this.fallbackFormat = format;
        this.currencySymbol = symbol == null ? "" : symbol;
        this.useProviderFormat = useProviderFormat;
    }

    /** Looks up the Vault economy. Called on enable and whenever another plugin registers a service. */
    public void refresh(Server server) {
        if (manualProvider) {
            return;
        }
        if (server.getPluginManager().getPlugin("Vault") == null) {
            provider = null;
            return;
        }
        EconomyProvider found = VaultEconomyProvider.lookup(server);
        if (found != null && !Objects.equals(found, provider)) {
            logger.info("Hooked into economy provider: " + found.name());
        }
        provider = found;
    }

    /** Uses a specific economy back-end instead of Vault ({@code null} returns to Vault lookup). */
    public void setProvider(EconomyProvider economy) {
        this.provider = economy;
        this.manualProvider = economy != null;
    }

    /** The main money plus every currency plugins registered (API 8). */
    public CurrencyRegistry currencies() {
        return currencies;
    }

    public boolean isAvailable() {
        EconomyProvider p = provider;
        return p != null && p.isEnabled();
    }

    public String providerName() {
        EconomyProvider p = provider;
        return p != null && p.isEnabled() ? p.name() : "none";
    }

    public double getBalance(OfflinePlayer player) {
        EconomyProvider p = provider;
        return p != null && p.isEnabled() ? p.getBalance(player) : 0;
    }

    public boolean has(OfflinePlayer player, double amount) {
        EconomyProvider p = provider;
        return p != null && p.isEnabled() && p.has(player, amount);
    }

    public EconomyResult withdraw(OfflinePlayer player, double amount) {
        if (!validAmount(amount)) {
            return EconomyResult.fail(amount, getBalance(player), "Invalid amount");
        }
        EconomyProvider p = provider;
        if (p == null || !p.isEnabled()) {
            return EconomyResult.fail(amount, 0, "No economy plugin is installed");
        }
        double rounded = round(amount, p.fractionalDigits());
        if (!p.has(player, rounded)) {
            return EconomyResult.fail(amount, p.getBalance(player), "Insufficient funds");
        }
        return p.withdraw(player, rounded);
    }

    public EconomyResult deposit(OfflinePlayer player, double amount) {
        if (!validAmount(amount)) {
            return EconomyResult.fail(amount, getBalance(player), "Invalid amount");
        }
        EconomyProvider p = provider;
        if (p == null || !p.isEnabled()) {
            return EconomyResult.fail(amount, 0, "No economy plugin is installed");
        }
        return p.deposit(player, round(amount, p.fractionalDigits()));
    }

    /**
     * Moves money between two players. If the deposit fails after the withdrawal succeeded,
     * the withdrawal is refunded.
     */
    public EconomyResult transfer(OfflinePlayer from, OfflinePlayer to, double amount) {
        EconomyResult withdrawn = withdraw(from, amount);
        if (!withdrawn.success()) {
            return withdrawn;
        }
        EconomyResult deposited = deposit(to, amount);
        if (!deposited.success()) {
            EconomyResult refund = deposit(from, amount);
            if (!refund.success()) {
                logger.error("Economy refund failed for " + from.getUniqueId() + " amount " + amount + ": " + refund.error());
            }
            return EconomyResult.fail(amount, getBalance(from), deposited.error());
        }
        return withdrawn;
    }

    public String format(double amount) {
        EconomyProvider p = provider;
        if (useProviderFormat && p != null && p.isEnabled()) {
            try {
                String formatted = p.format(amount);
                if (formatted != null) {
                    return formatted;
                }
            } catch (RuntimeException e) {
                logger.debug("Economy provider format failed: " + e.getMessage());
            }
        }
        return currencySymbol + fallbackFormat.format(amount);
    }

    private static boolean validAmount(double amount) {
        return amount >= 0 && !Double.isNaN(amount) && !Double.isInfinite(amount);
    }

    /**
     * {@code amount} rounded down to what the wallet can hold exactly, and never finer than cents. Money computed by a
     * plugin that keeps its own records (a tax, interest) goes through this so the record and the wallet agree.
     */
    public double floor(double amount) {
        return BigDecimal.valueOf(amount).setScale(centDigits(), RoundingMode.DOWN).doubleValue();
    }

    /** {@link #floor(double)} for amounts counted in cents (1/100 of a currency unit). */
    public long floorCents(long cents) {
        int digits = centDigits();
        return cents - cents % (digits == 0 ? 100 : digits == 1 ? 10 : 1);
    }

    /** True if the wallet can hold this many cents exactly. */
    public boolean holdsCents(long cents) {
        return floorCents(cents) == cents;
    }

    /** True unless the wallet keeps fewer than two decimals and would round {@code amount}. */
    public boolean holds(double amount) {
        int digits = centDigits();
        return digits == 2 || BigDecimal.valueOf(amount).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().scale() <= digits;
    }

    private int centDigits() {
        EconomyProvider p = provider;
        int digits = p == null ? 2 : p.fractionalDigits();
        return digits < 0 || digits > 2 ? 2 : digits;
    }

    private static double round(double amount, int digits) {
        int scale = digits < 0 || digits > 8 ? 2 : digits;
        return BigDecimal.valueOf(amount).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }
}
