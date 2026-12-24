package dev.nexus.panels;

/** Short time spans for menu text. */
public final class Durations {

    private Durations() {
    }

    /** {@code 3d 4h}, {@code 2h 5m} or {@code 40s}: the two largest units that are not zero. */
    public static String compact(long seconds) {
        if (seconds < 0) {
            seconds = 0;
        }
        long d = seconds / 86400;
        long h = seconds % 86400 / 3600;
        long m = seconds % 3600 / 60;
        long s = seconds % 60;
        if (d > 0) {
            return d + "d " + h + "h";
        }
        if (h > 0) {
            return h + "h " + m + "m";
        }
        if (m > 0) {
            return m + "m " + s + "s";
        }
        return s + "s";
    }

    /** How long ago a time was: {@code 5m ago}, {@code 2d ago}, or {@code just now}. */
    public static String ago(long millis, long now) {
        long seconds = Math.max(0, (now - millis) / 1000);
        if (seconds < 45) {
            return "just now";
        }
        return compact(seconds).split(" ")[0] + " ago";
    }
}
