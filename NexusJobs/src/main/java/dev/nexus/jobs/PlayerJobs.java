package dev.nexus.jobs;

import java.util.LinkedHashMap;
import java.util.Map;

/** A player's jobs while online (main thread only). Jobs they left keep their level and are inactive. */
public final class PlayerJobs {

    /** Progress in one job. */
    public static final class Entry {
        public int level;
        public double xp;
        public double total;
        public double earned;
        public long actions;
        public boolean active;
        public long joinedAt;
        public boolean dirty;

        public Entry(int level, double xp, double total, double earned, long actions, boolean active, long joinedAt) {
            this.level = level;
            this.xp = xp;
            this.total = total;
            this.earned = earned;
            this.actions = actions;
            this.active = active;
            this.joinedAt = joinedAt;
        }
    }

    /** Read by PlaceholderAPI off the main thread, so concurrent (Stage 5); iterate in catalog order where order matters. */
    public final Map<String, Entry> jobs = new java.util.concurrent.ConcurrentHashMap<>();
    /** Day (epoch day in the server's time zone) the daily counters belong to. */
    public long day;
    public double moneyToday;
    public double xpToday;
    public boolean dailyDirty;
    /** Salary earned but not claimed yet (salary.delivery: claim), and how many pay intervals it covers. */
    public double salaryStored;
    public int salaryIntervals;
    public boolean salaryDirty;

    public Entry get(String job) {
        return jobs.get(job);
    }

    public Entry getOrCreate(String job) {
        return jobs.computeIfAbsent(job, k -> new Entry(1, 0, 0, 0, 0, false, 0));
    }

    public boolean isIn(String job) {
        Entry e = jobs.get(job);
        return e != null && e.active;
    }

    public int activeCount() {
        int n = 0;
        for (Entry e : jobs.values()) {
            if (e.active) {
                n++;
            }
        }
        return n;
    }

    /** Sum of the levels of the active jobs (used by the daily limit formulas). */
    public int activeLevels() {
        int n = 0;
        for (Entry e : jobs.values()) {
            if (e.active) {
                n += e.level;
            }
        }
        return n;
    }
}
