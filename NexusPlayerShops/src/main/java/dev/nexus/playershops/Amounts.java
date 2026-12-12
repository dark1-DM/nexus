package dev.nexus.playershops;

import java.util.Locale;
import java.util.OptionalLong;

/** Reads and writes money typed by players as cents. Accepts 1500, 1500.50, 2k, 1.5m, 3b. */
public final class Amounts {

    private Amounts() {
    }

    public static OptionalLong parse(String text) {
        if (text == null) {
            return OptionalLong.empty();
        }
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return OptionalLong.empty();
        }
        double mult = 1;
        char last = t.charAt(t.length() - 1);
        if (last == 'k' || last == 'm' || last == 'b') {
            mult = last == 'k' ? 1_000 : last == 'm' ? 1_000_000 : 1_000_000_000;
            t = t.substring(0, t.length() - 1);
        }
        if (!t.matches("\\d{1,12}(\\.\\d{1,2})?")) {
            return OptionalLong.empty();
        }
        long cents = Math.round(Double.parseDouble(t) * mult * 100);
        return cents > 0 && cents < 1_000_000_000_000_00L ? OptionalLong.of(cents) : OptionalLong.empty();
    }

    public static String format(long cents) {
        long abs = Math.abs(cents);
        String s = String.format(Locale.ROOT, "%,d", abs / 100);
        long frac = abs % 100;
        return (cents < 0 ? "-" : "") + s + (frac == 0 ? "" : String.format(Locale.ROOT, ".%02d", frac));
    }
}
