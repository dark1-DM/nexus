package dev.nexus.analytics;

import java.util.List;
import java.util.Map;

/**
 * What happened over a period. {@code daily} holds one entry per day, oldest first.
 * {@code retentionDay1} and {@code retentionDay7} are percentages (-1 when nobody was new that long ago).
 */
public record Report(int days, List<Day> daily, int uniquePlayers, int newPlayers, int peakOnline, long avgSessionMs, long totalPlaytimeMs,
                     int sessions, double retentionDay1, double retentionDay7, double avgTps, Map<String, Long> counters) {

    /** One calendar day (in the configured zone). */
    public record Day(java.time.LocalDate date, int active, int fresh, int peak) {
    }
}
