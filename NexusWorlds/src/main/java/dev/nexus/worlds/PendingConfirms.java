package dev.nexus.worlds;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Delete and regenerate need two steps typed by the same sender: the command arms the action, then {@code /worlds confirm <name>}
 * runs it. An armed action expires, belongs to one sender and one world, and can be used once.
 */
public final class PendingConfirms {

    public enum Action { DELETE, REGENERATE }

    private record Armed(Action action, String world, Long seed, long expires) {
    }

    private final LongSupplier clock;
    private final Map<String, Armed> armed = new HashMap<>();

    public PendingConfirms(LongSupplier clock) {
        this.clock = clock;
    }

    public synchronized void arm(String sender, Action action, String world, Long seed, int seconds) {
        armed.put(key(sender), new Armed(action, world, seed, clock.getAsLong() + seconds * 1000L));
    }

    /** What the sender armed and confirmed, if it matches and is still valid. The action is used up either way a match is found. */
    public synchronized java.util.Optional<Pending> take(String sender, String world) {
        Armed a = armed.get(key(sender));
        if (a == null || a.expires() < clock.getAsLong()) {
            armed.remove(key(sender));
            return java.util.Optional.empty();
        }
        if (!a.world().equals(world)) {
            return java.util.Optional.empty();
        }
        armed.remove(key(sender));
        return java.util.Optional.of(new Pending(a.action(), a.world(), a.seed()));
    }

    public record Pending(Action action, String world, Long seed) {
    }

    private static String key(String sender) {
        return sender.toLowerCase(Locale.ROOT);
    }
}
