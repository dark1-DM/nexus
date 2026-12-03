package dev.nexus.core.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Formats and parses durations such as {@code 1d 2h 5m 3s}. Unit labels are configurable
 * through NexusCore's messages ({@code time.*}).
 */
public final class TimeFormatter {

    private static final Pattern PART = Pattern.compile("(\\d+)\\s*(w|d|h|m|s)", Pattern.CASE_INSENSITIVE);

    private volatile String weeks = "w";
    private volatile String days = "d";
    private volatile String hours = "h";
    private volatile String minutes = "m";
    private volatile String seconds = "s";
    private volatile String now = "now";

    public void setLabels(String weeks, String days, String hours, String minutes, String seconds, String now) {
        this.weeks = weeks;
        this.days = days;
        this.hours = hours;
        this.minutes = minutes;
        this.seconds = seconds;
        this.now = now;
    }

    private volatile java.time.format.DateTimeFormatter date =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT);
    private volatile java.time.format.DateTimeFormatter dateTime =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    /** Sets the date patterns (NexusCore config.yml {@code formats.date} / {@code formats.date-time}). Invalid ones are ignored. */
    public void setDateFormats(String datePattern, String dateTimePattern) {
        try {
            date = java.time.format.DateTimeFormatter.ofPattern(datePattern, Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            // keep the previous pattern
        }
        try {
            dateTime = java.time.format.DateTimeFormatter.ofPattern(dateTimePattern, Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            // keep the previous pattern
        }
    }

    /** A point in time as a date in the server's time zone. */
    public String formatDate(long epochMillis) {
        return date.format(java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault()));
    }

    /** A point in time as date and time in the server's time zone. */
    public String formatDateTime(long epochMillis) {
        return dateTime.format(java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault()));
    }

    /** Formats milliseconds, rounding up to the next whole second. */
    public String formatMillis(long millis) {
        return formatSeconds((millis + 999) / 1000);
    }

    public String formatSeconds(long totalSeconds) {
        if (totalSeconds <= 0) {
            return now;
        }
        long w = totalSeconds / 604_800;
        long d = (totalSeconds % 604_800) / 86_400;
        long h = (totalSeconds % 86_400) / 3_600;
        long m = (totalSeconds % 3_600) / 60;
        long s = totalSeconds % 60;
        StringBuilder sb = new StringBuilder();
        append(sb, w, weeks);
        append(sb, d, days);
        append(sb, h, hours);
        append(sb, m, minutes);
        append(sb, s, seconds);
        return sb.toString();
    }

    private static void append(StringBuilder sb, long value, String label) {
        if (value > 0) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(value).append(label);
        }
    }

    /**
     * Parses durations like {@code 90}, {@code 1h30m}, {@code 2d 4h}. A bare number is seconds.
     *
     * @return seconds, or -1 if the text is not a valid duration
     */
    public static long parseSeconds(String text) {
        if (text == null || text.isBlank()) {
            return -1;
        }
        String trimmed = text.trim().toLowerCase(Locale.ROOT);
        if (trimmed.chars().allMatch(Character::isDigit)) {
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        Matcher m = PART.matcher(trimmed);
        long total = 0;
        int consumed = 0;
        while (m.find()) {
            if (!trimmed.substring(consumed, m.start()).isBlank()) {
                return -1;
            }
            long value = Long.parseLong(m.group(1));
            total += switch (m.group(2).toLowerCase(Locale.ROOT)) {
                case "w" -> value * 604_800;
                case "d" -> value * 86_400;
                case "h" -> value * 3_600;
                case "m" -> value * 60;
                default -> value;
            };
            consumed = m.end();
        }
        if (consumed == 0 || !trimmed.substring(consumed).isBlank()) {
            return -1;
        }
        return total;
    }
}
