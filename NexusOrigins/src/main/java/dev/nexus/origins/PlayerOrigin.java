package dev.nexus.origins;

import java.util.HashMap;
import java.util.Map;

/** A player's origin and per-origin progress while online (main thread only). */
public final class PlayerOrigin {

    /** Progress in one origin (kept when switching away, unless switching resets it). */
    public static final class Progress {
        public int level;
        public double xp;
        public double total;
        public long timeMillis;
        public long abilityUses;
        public boolean dirty;

        public Progress(int level, double xp, double total, long timeMillis, long abilityUses) {
            this.level = level;
            this.xp = xp;
            this.total = total;
            this.timeMillis = timeMillis;
            this.abilityUses = abilityUses;
        }
    }

    /** Current origin id, or null when none was picked yet. */
    public String origin;
    public int switches;
    public long lastSwitch;
    public long pickedAt;
    public boolean dirty;
    public final Map<String, Progress> progress = new java.util.concurrent.ConcurrentHashMap<>();

    public Progress current() {
        return origin == null ? null : progress.computeIfAbsent(origin, k -> new Progress(1, 0, 0, 0, 0));
    }

    public int level() {
        Progress p = origin == null ? null : progress.get(origin);
        return p == null ? 1 : p.level;
    }
}
