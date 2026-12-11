package dev.nexus.moderation;

import java.util.Locale;
import java.util.OptionalLong;

/** Reads "30m", "2h", "1d12h", "1w" and "perm". Result is milliseconds; 0 means permanent. */
public final class Durations {

    private Durations() {
    }

    public static OptionalLong parse(String text) {
        if (text == null || text.isBlank()) {
            return OptionalLong.empty();
        }
        String t = text.toLowerCase(Locale.ROOT).trim();
        if (t.equals("perm") || t.equals("permanent") || t.equals("forever")) {
            return OptionalLong.of(0);
        }
        long total = 0;
        int i = 0;
        boolean any = false;
        while (i < t.length()) {
            int start = i;
            while (i < t.length() && Character.isDigit(t.charAt(i))) {
                i++;
            }
            if (start == i || i >= t.length() || i - start > 9) {
                return OptionalLong.empty();
            }
            long n = Long.parseLong(t.substring(start, i));
            long unit = switch (t.charAt(i)) {
                case 's' -> 1_000L;
                case 'm' -> 60_000L;
                case 'h' -> 3_600_000L;
                case 'd' -> 86_400_000L;
                case 'w' -> 7 * 86_400_000L;
                default -> -1L;
            };
            if (unit < 0) {
                return OptionalLong.empty();
            }
            total += n * unit;
            i++;
            any = true;
            if (total > 3650L * 86_400_000L) {
                return OptionalLong.empty();
            }
        }
        return any && total > 0 ? OptionalLong.of(total) : OptionalLong.empty();
    }

    /** "1d 2h", "45m", "permanent". */
    public static String format(long millis) {
        if (millis <= 0) {
            return "permanent";
        }
        long s = Math.max(1, millis / 1000);
        StringBuilder out = new StringBuilder();
        long[] sizes = {604_800, 86_400, 3_600, 60, 1};
        String[] names = {"w", "d", "h", "m", "s"};
        int parts = 0;
        for (int i = 0; i < sizes.length && parts < 2; i++) {
            long n = s / sizes[i];
            if (n > 0) {
                out.append(out.isEmpty() ? "" : " ").append(n).append(names[i]);
                s -= n * sizes[i];
                parts++;
            }
        }
        return out.toString();
    }
}
