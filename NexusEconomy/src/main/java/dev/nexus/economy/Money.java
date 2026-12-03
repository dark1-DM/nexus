package dev.nexus.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Amounts are stored as whole "units" of 1/10,000 of the currency in a {@code long}, so additions are exact
 * (no floating-point drift) and the database column is a plain BIGINT on both SQLite and MySQL.
 */
public final class Money {

    public static final int SCALE = 4;
    public static final long UNIT = 10_000L;
    /** Largest amount accepted anywhere (about 900 billion), far below where a long would overflow on addition. */
    public static final long MAX_UNITS = 9_000_000_000_000_000L;

    private Money() {
    }

    /** Converts a currency amount to units, rounded half-up to {@code decimals}; -1 for NaN, infinite or too large. */
    public static long fromDouble(double amount, int decimals) {
        if (Double.isNaN(amount) || Double.isInfinite(amount)) {
            return -1;
        }
        return fromDecimal(BigDecimal.valueOf(Math.abs(amount)), decimals) * (amount < 0 ? -1 : 1);
    }

    static long fromDecimal(BigDecimal value, int decimals) {
        BigDecimal scaled = value.setScale(decimals, RoundingMode.HALF_UP).movePointRight(SCALE);
        if (scaled.compareTo(BigDecimal.valueOf(MAX_UNITS)) > 0) {
            return -1;
        }
        return scaled.longValueExact();
    }

    public static double toDouble(long units) {
        return BigDecimal.valueOf(units).movePointLeft(SCALE).doubleValue();
    }

    public static BigDecimal toDecimal(long units) {
        return BigDecimal.valueOf(units).movePointLeft(SCALE);
    }

    /** Rounds units to the configured decimals (half-up). */
    public static long round(long units, int decimals) {
        return fromDecimal(toDecimal(Math.abs(units)), decimals) * (units < 0 ? -1 : 1);
    }

    /**
     * Parses a player-typed amount: "250", "1,250.50", "1.5k", "2m", "1b". Returns empty for anything negative,
     * zero, malformed or too large. Extra decimals are rounded to {@code decimals}.
     */
    public static OptionalLong parse(String text, int decimals, boolean suffixes) {
        if (text == null) {
            return OptionalLong.empty();
        }
        String s = text.strip().replace(",", "").replace("_", "").toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.length() > 24) {
            return OptionalLong.empty();
        }
        BigDecimal multiplier = BigDecimal.ONE;
        if (suffixes) {
            char last = s.charAt(s.length() - 1);
            int power = switch (last) {
                case 'k' -> 3;
                case 'm' -> 6;
                case 'b' -> 9;
                case 't' -> 12;
                default -> 0;
            };
            if (power > 0) {
                multiplier = BigDecimal.TEN.pow(power);
                s = s.substring(0, s.length() - 1);
            }
        }
        if (!s.matches("\\d+(\\.\\d+)?|\\.\\d+")) {
            return OptionalLong.empty();
        }
        BigDecimal value;
        try {
            value = new BigDecimal(s).multiply(multiplier);
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
        long units = fromDecimal(value, decimals);
        return units <= 0 ? OptionalLong.empty() : OptionalLong.of(units);
    }
}
