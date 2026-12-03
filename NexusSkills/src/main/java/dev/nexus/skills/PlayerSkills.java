package dev.nexus.skills;

import java.util.HashMap;
import java.util.Map;

/** One player's skill levels, cached while they are online. Only touched on the main thread. */
public final class PlayerSkills {

    /** Level and XP of one skill. {@code xp} is progress towards the next level; {@code total} counts everything. */
    public static final class Entry {
        int level;
        double xp;
        double total;
        long actions;
        boolean dirty;

        Entry(int level, double xp, double total, long actions) {
            this.level = level;
            this.xp = xp;
            this.total = total;
            this.actions = actions;
        }

        public int level() {
            return level;
        }

        public double xp() {
            return xp;
        }

        public double total() {
            return total;
        }

        public long actions() {
            return actions;
        }
    }

    final Map<String, Entry> skills = new java.util.concurrent.ConcurrentHashMap<>();

    public Entry get(String skill) {
        return skills.computeIfAbsent(skill, k -> new Entry(1, 0, 0, 0));
    }

    public Entry peek(String skill) {
        return skills.get(skill);
    }

    public int level(String skill) {
        Entry e = skills.get(skill);
        return e == null ? 1 : e.level;
    }

    public Map<String, Entry> entries() {
        return skills;
    }
}
