package dev.nexus.core.util;

import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs an action once per key every period, spread evenly over the period instead of all keys in the same tick.
 * <p>
 * Used for autosaves: with 100 players and a 5 minute period, every 5 minutes each player is saved once, about one
 * player every 3 seconds, rather than 100 snapshots and 100 queued writes in one tick. Every Nexus plugin that saves on a
 * timer uses it, and each plugin's cycle starts at a different offset, so the plugins don't save in the same tick either.
 * <p>
 * At the start of each cycle the current keys are taken; keys added during a cycle are handled in the next one. The
 * action runs on the main thread. Main thread only.
 *
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class StaggeredTask<K> {

    private final long periodTicks;
    private final long stepTicks;
    private final Supplier<? extends Collection<K>> keys;
    private final Consumer<K> action;
    private final Consumer<RuntimeException> onError;
    private final Deque<K> queue = new ArrayDeque<>();
    private long stepsLeft;
    private BukkitTask task;

    StaggeredTask(long periodTicks, long stepTicks, Supplier<? extends Collection<K>> keys, Consumer<K> action,
                  Consumer<RuntimeException> onError) {
        this.periodTicks = Math.max(1, periodTicks);
        this.stepTicks = Math.max(1, Math.min(stepTicks, this.periodTicks));
        this.keys = keys;
        this.action = action;
        this.onError = onError;
    }

    /**
     * Starts a staggered task. {@code stepTicks} is how often a slice runs (20 = once per second is a good default).
     * The first cycle starts after {@code initialDelayTicks}.
     */
    public static <K> StaggeredTask<K> start(Plugin plugin, long periodTicks, long stepTicks, long initialDelayTicks,
                                             Supplier<? extends Collection<K>> keys, Consumer<K> action) {
        StaggeredTask<K> t = new StaggeredTask<>(periodTicks, stepTicks, keys, action,
                e -> plugin.getLogger().warning("Scheduled save failed: " + e));
        t.task = plugin.getServer().getScheduler().runTaskTimer(plugin, t::step, Math.max(1, initialDelayTicks), t.stepTicks);
        return t;
    }

    /** Runs one slice. Package-private for tests. */
    void step() {
        if (stepsLeft <= 0) {
            queue.clear();
            queue.addAll(keys.get());
            stepsLeft = Math.max(1, periodTicks / stepTicks);
        }
        long slice = (queue.size() + stepsLeft - 1) / stepsLeft; // ceiling: the queue is empty after the last step
        stepsLeft--;
        for (long i = 0; i < slice && !queue.isEmpty(); i++) {
            K key = queue.poll();
            try {
                action.accept(key);
            } catch (RuntimeException e) {
                onError.accept(e); // one bad entry must not stop the others from saving
            }
        }
    }

    /** Runs the action for every key not yet handled in this cycle, now. Used before a full save on shutdown. */
    public void drain() {
        while (!queue.isEmpty()) {
            K key = queue.poll();
            try {
                action.accept(key);
            } catch (RuntimeException e) {
                onError.accept(e);
            }
        }
        stepsLeft = 0;
    }

    public void cancel() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        queue.clear();
        stepsLeft = 0;
    }

    public boolean isRunning() {
        return task != null && !task.isCancelled();
    }

    int queued() {
        return queue.size();
    }

    /** A start offset in ticks for {@code name} within {@code period}, so plugins with the same period don't line up. */
    public static long offset(String name, long periodTicks) {
        return Math.floorMod(name.hashCode(), Math.max(1, periodTicks));
    }
}
