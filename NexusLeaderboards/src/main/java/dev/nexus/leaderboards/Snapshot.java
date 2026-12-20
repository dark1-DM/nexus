package dev.nexus.leaderboards;

import java.util.List;

/** A ranking as it was at {@code at} (epoch milliseconds). */
public record Snapshot(List<Entry> entries, long at) {

    public static final Snapshot EMPTY = new Snapshot(List.of(), 0);
}
