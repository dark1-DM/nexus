package dev.nexus.economy;

import dev.nexus.core.config.ConfigFile;

import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/** Values from config.yml, read once per (re)load. Money values are in units (see {@link Money}). */
public record EconomySettings(
        Mode mode,
        CurrencyFormat format,
        String nameSingular,
        String namePlural,
        boolean allowSuffixes,
        long startingBalance,
        long maxBalance,
        long payMin,
        long payMax,
        long payCooldownMillis,
        long payConfirmAbove,
        boolean payOffline,
        double payTaxPercent,
        long largeTransactionAlert,
        long incomePerMinuteAlert,
        int retentionDays,
        int baltopSize,
        int baltopRefreshSeconds,
        List<String> baltopExclude,
        long saveDelayTicks) {

    public enum Mode { AUTO, NEXUS, EXTERNAL }

    public static EconomySettings from(ConfigFile c, Logger log) {
        Mode mode;
        try {
            mode = Mode.valueOf(c.getString("provider", "auto").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning("provider must be auto, nexus or external; using auto.");
            mode = Mode.AUTO;
        }
        int decimals = c.getInt("currency.decimals", 2);
        if (decimals < 0 || decimals > Money.SCALE) {
            log.warning("currency.decimals must be 0-" + Money.SCALE + "; using 2.");
            decimals = 2;
        }
        CurrencyFormat format = new CurrencyFormat(c.getString("currency.symbol", "$"),
                c.getBoolean("currency.symbol-after", false), decimals);
        double tax = c.getDouble("pay.tax-percent", 0);
        if (tax < 0 || tax >= 100) {
            log.warning("pay.tax-percent must be between 0 and 100; using 0.");
            tax = 0;
        }
        return new EconomySettings(mode, format,
                c.getString("currency.name-singular", "Dollar"),
                c.getString("currency.name-plural", "Dollars"),
                c.getBoolean("currency.allow-suffixes", true),
                units(c, "starting-balance", 100, decimals, log),
                units(c, "max-balance", 0, decimals, log),
                units(c, "pay.min-amount", 1, decimals, log),
                units(c, "pay.max-amount", 0, decimals, log),
                Math.max(0, c.getLong("pay.cooldown-seconds", 3)) * 1000L,
                units(c, "pay.confirm-above", 0, decimals, log),
                c.getBoolean("pay.allow-offline", true),
                tax,
                units(c, "alerts.large-transaction", 0, decimals, log),
                units(c, "alerts.income-per-minute", 0, decimals, log),
                Math.max(0, c.getInt("history.retention-days", 90)),
                Math.max(1, Math.min(10_000, c.getInt("baltop.size", 100))),
                Math.max(5, c.getInt("baltop.refresh-seconds", 60)),
                c.getStringList("baltop.exclude"),
                Math.max(1, c.getLong("save-delay-ticks", 20)));
    }

    private static long units(ConfigFile c, String path, double def, int decimals, Logger log) {
        double value = c.getDouble(path, def);
        long units = Money.fromDouble(value, decimals);
        if (units < 0 && value > 0 && !Double.isInfinite(value)) {
            log.warning(path + " is above the highest supported amount (" + Money.toDecimal(Money.MAX_UNITS).toPlainString()
                    + "); using that.");
            return Money.MAX_UNITS;
        }
        if (units < 0) {
            log.warning(path + " must be a positive number; using " + def + ".");
            return Money.fromDouble(def, decimals);
        }
        return units;
    }

    /** Tax in units for a payment, rounded down so the receiver never gets less than shown. */
    public long taxFor(long amount) {
        if (payTaxPercent <= 0) {
            return 0;
        }
        return Money.toDecimal(amount).multiply(java.math.BigDecimal.valueOf(payTaxPercent / 100.0))
                .setScale(format.decimals(), java.math.RoundingMode.DOWN).movePointRight(Money.SCALE).longValue();
    }
}
