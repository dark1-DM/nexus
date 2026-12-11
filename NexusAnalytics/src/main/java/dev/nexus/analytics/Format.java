package dev.nexus.analytics;

import java.util.Locale;

/** Small text helpers for reports. */
public final class Format {

    private Format() {
    }

    public static String duration(long ms) {
        long m = ms / 60_000;
        if (m < 1) {
            return Math.max(0, ms / 1000) + "s";
        }
        long h = m / 60;
        return h > 0 ? h + "h " + (m % 60) + "m" : m + "m";
    }

    public static String percent(double p) {
        return p < 0 ? "n/a" : String.format(Locale.ROOT, "%.0f%%", p);
    }

    public static String tps(double t) {
        return t <= 0 ? "n/a" : String.format(Locale.ROOT, "%.1f", t);
    }
}
