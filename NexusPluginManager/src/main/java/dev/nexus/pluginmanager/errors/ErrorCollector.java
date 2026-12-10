package dev.nexus.pluginmanager.errors;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Counts warnings and errors by fingerprint. Memory is bounded: at most {@code maxGroups} groups are kept (the one
 * seen longest ago is dropped first) and each keeps one sample message and a short sample stack trace, never one
 * record per occurrence. Safe to call from any thread, including the logging thread; it never logs itself.
 */
public final class ErrorCollector {

    static final int MAX_MESSAGE = 300;
    static final int STACK_LINES = 8;
    private static final Pattern NUMBERS = Pattern.compile("\\d+");
    private static final Pattern UUIDS = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final Map<String, Entry> groups = new ConcurrentHashMap<>();
    private final int maxGroups;
    private final LongSupplier clock;
    private final AtomicLong total = new AtomicLong();
    private volatile Attributor attributor;

    private static final class Entry {
        final String key;
        final String id;
        final String fingerprint;
        final String plugin;
        final Attribution.Method method;
        final String level;
        final String exception;
        final String message;
        final String stack;
        final long firstSeen;
        long count;
        long lastSeen;
        boolean dirty;

        Entry(String key, String fingerprint, Attribution attribution, String level, String exception, String message,
              String stack, long firstSeen, long count, long lastSeen) {
            this.key = key;
            this.id = fingerprint.substring(0, 8);
            this.fingerprint = fingerprint;
            this.plugin = attribution.plugin();
            this.method = attribution.method();
            this.level = level;
            this.exception = exception;
            this.message = message;
            this.stack = stack;
            this.firstSeen = firstSeen;
            this.count = count;
            this.lastSeen = lastSeen;
        }

        synchronized ErrorGroup view() {
            return new ErrorGroup(id, fingerprint, plugin, method, level, exception, message, stack, count, firstSeen, lastSeen);
        }
    }

    public ErrorCollector(Attributor attributor, int maxGroups, LongSupplier clock) {
        this.attributor = attributor;
        this.maxGroups = Math.max(10, maxGroups);
        this.clock = clock;
    }

    /** Replaces the attributor when the plugin list changes. */
    public void attributor(Attributor attributor) {
        this.attributor = attributor;
    }

    /**
     * Records one log entry.
     *
     * @param level      {@code WARN} or {@code ERROR}
     * @param loggerName name of the logger, may be null
     * @param message    formatted message, may be null
     * @param thrown     attached exception, may be null
     */
    public void record(String level, String loggerName, String message, Throwable thrown) {
        long now = clock.getAsLong();
        String text = message == null ? "" : message;
        Attribution attribution = attributor.attribute(loggerName, text, thrown);
        String exception = thrown == null ? "" : thrown.getClass().getName();
        String fingerprint = fingerprint(level, exception, thrown, text);
        String key = attribution.plugin() + "|" + fingerprint;
        total.incrementAndGet();
        Entry entry = groups.get(key);
        if (entry == null) {
            Entry fresh = new Entry(key, fingerprint, attribution, level, exception, shorten(text), stack(thrown), now, 0, now);
            entry = groups.putIfAbsent(key, fresh);
            if (entry == null) {
                entry = fresh;
                trim();
            }
        }
        synchronized (entry) {
            entry.count++;
            entry.lastSeen = now;
            entry.dirty = true;
        }
    }

    /** Adds a group loaded from storage (before any live entries arrive). */
    public void restore(ErrorGroup group) {
        String key = group.plugin() + "|" + group.fingerprint();
        groups.putIfAbsent(key, new Entry(key, group.fingerprint(), new Attribution(group.plugin(), group.method()),
                group.level(), group.exception(), group.message(), group.stack(), group.firstSeen(), group.count(), group.lastSeen()));
        trim();
    }

    /** Groups changed since the last call, for storage; clears their changed flag. */
    public List<ErrorGroup> takeDirty() {
        List<ErrorGroup> out = new ArrayList<>();
        for (Entry entry : groups.values()) {
            synchronized (entry) {
                if (entry.dirty) {
                    entry.dirty = false;
                    out.add(entry.view());
                }
            }
        }
        return out;
    }

    /** All groups, most recently seen first. */
    public List<ErrorGroup> groups() {
        List<ErrorGroup> out = new ArrayList<>();
        groups.values().forEach(e -> out.add(e.view()));
        out.sort(Comparator.comparingLong(ErrorGroup::lastSeen).reversed().thenComparing(ErrorGroup::id));
        return out;
    }

    /** Removes the groups of one plugin (or all when {@code plugin} is null); returns the removed groups. */
    public List<ErrorGroup> clear(String plugin) {
        List<ErrorGroup> removed = new ArrayList<>();
        groups.values().removeIf(e -> {
            if (plugin == null || e.plugin.equalsIgnoreCase(plugin)) {
                removed.add(e.view());
                return true;
            }
            return false;
        });
        return removed;
    }

    /** Occurrences recorded since start (groups that were trimmed still count). */
    public long totalOccurrences() {
        return total.get();
    }

    private void trim() {
        while (groups.size() > maxGroups) {
            groups.values().stream().min(Comparator.comparingLong(e -> e.lastSeen)).ifPresent(e -> groups.remove(e.key));
        }
    }

    static String shorten(String text) {
        String single = text.replace('\r', ' ').replace('\n', ' ').strip();
        return single.length() <= MAX_MESSAGE ? single : single.substring(0, MAX_MESSAGE) + "...";
    }

    static String stack(Throwable thrown) {
        if (thrown == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(thrown.getClass().getName());
        if (thrown.getMessage() != null) {
            sb.append(": ").append(shorten(thrown.getMessage()));
        }
        StackTraceElement[] frames = thrown.getStackTrace();
        for (int i = 0; i < Math.min(STACK_LINES, frames.length); i++) {
            sb.append("\n    at ").append(frames[i]);
        }
        return sb.toString();
    }

    static String fingerprint(String level, String exception, Throwable thrown, String message) {
        StringBuilder basis = new StringBuilder(level).append('|').append(exception).append('|');
        if (thrown != null) {
            StackTraceElement[] frames = thrown.getStackTrace();
            for (int i = 0; i < Math.min(3, frames.length); i++) {
                basis.append(frames[i].getClassName()).append('.').append(frames[i].getMethodName()).append(';');
            }
        }
        String normalized = UUIDS.matcher(message).replaceAll("#");
        normalized = NUMBERS.matcher(normalized).replaceAll("#");
        basis.append('|').append(normalized.length() > 120 ? normalized.substring(0, 120) : normalized);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(basis.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }
}
