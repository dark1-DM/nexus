package dev.nexus.panels;

import dev.nexus.economy.AccountRepository.Flow;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Money that came into the economy and left it, per day, from the history table's grouped rows. A group counts as money
 * in when its sum is positive and as money out when it is negative. The label of a group is its source when it has one
 * (the plugin that deposited or withdrew), otherwise its kind (admin give, tax, ...).
 *
 * @param in      money in, one entry per day, oldest first
 * @param out     money out (as a positive number), same days
 * @param sources money in by label, largest first
 * @param sinks   money out by label (positive), largest first
 */
public record FlowSummary(long[] in, long[] out, Map<String, Long> sources, Map<String, Long> sinks) {

    public static FlowSummary of(List<Flow> rows, long firstDay, int days) {
        long[] in = new long[days];
        long[] out = new long[days];
        Map<String, Long> sources = new LinkedHashMap<>();
        Map<String, Long> sinks = new LinkedHashMap<>();
        for (Flow row : rows) {
            int index = (int) (row.day() - firstDay);
            if (index < 0 || index >= days || row.sum() == 0) {
                continue;
            }
            String label = row.source().isEmpty() ? row.type().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') : row.source();
            if (row.sum() > 0) {
                in[index] += row.sum();
                sources.merge(label, row.sum(), Long::sum);
            } else {
                out[index] -= row.sum();
                sinks.merge(label, -row.sum(), Long::sum);
            }
        }
        return new FlowSummary(in, out, largestFirst(sources), largestFirst(sinks));
    }

    private static Map<String, Long> largestFirst(Map<String, Long> map) {
        List<Map.Entry<String, Long>> entries = new ArrayList<>(map.entrySet());
        entries.sort(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        Map<String, Long> sorted = new LinkedHashMap<>();
        entries.forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    public long totalIn() {
        long sum = 0;
        for (long v : in) {
            sum += v;
        }
        return sum;
    }

    public long totalOut() {
        long sum = 0;
        for (long v : out) {
            sum += v;
        }
        return sum;
    }
}
