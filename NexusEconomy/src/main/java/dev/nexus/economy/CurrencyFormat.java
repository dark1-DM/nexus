package dev.nexus.economy;

import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Formats units as text with the configured symbol and decimals, e.g. "$1,250.00" or "1.250 €". */
public final class CurrencyFormat {

    private final DecimalFormat format;
    private final DecimalFormat plain;
    private final String symbol;
    private final boolean symbolAfter;
    private final int decimals;

    public CurrencyFormat(String symbol, boolean symbolAfter, int decimals) {
        this.decimals = Math.max(0, Math.min(Money.SCALE, decimals));
        String fraction = this.decimals == 0 ? "" : "." + "0".repeat(this.decimals);
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        this.format = new DecimalFormat("#,##0" + fraction, symbols);
        this.format.setRoundingMode(RoundingMode.HALF_UP);
        this.plain = new DecimalFormat("0" + fraction, symbols);
        this.plain.setRoundingMode(RoundingMode.HALF_UP);
        this.symbol = symbol == null ? "" : symbol;
        this.symbolAfter = symbolAfter;
    }

    public int decimals() {
        return decimals;
    }

    public String symbol() {
        return symbol;
    }

    /** "$1,250.00" */
    public String format(long units) {
        String number = format.format(Money.toDecimal(Math.abs(units)));
        String sign = units < 0 ? "-" : "";
        return symbolAfter ? sign + number + (symbol.isEmpty() ? "" : " " + symbol) : sign + symbol + number;
    }

    /** "1250.00" (no symbol, no grouping), for placeholders that other plugins parse. */
    public String plain(long units) {
        return plain.format(Money.toDecimal(units));
    }

    public String format(double amount) {
        return format(Money.fromDouble(amount, decimals));
    }
}
