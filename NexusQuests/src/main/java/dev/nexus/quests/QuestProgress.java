package dev.nexus.quests;

/** Progress of one player on one quest in one period. Changed on the main thread only. */
public final class QuestProgress {

    private final String quest;
    private final String period;
    private final int[] counts;
    private boolean completed;
    private boolean claimed;
    private boolean dirty;

    public QuestProgress(String quest, String period, int[] counts, boolean completed, boolean claimed) {
        this.quest = quest;
        this.period = period;
        this.counts = counts;
        this.completed = completed;
        this.claimed = claimed;
    }

    public static QuestProgress fresh(Quest q, String period) {
        QuestProgress p = new QuestProgress(q.id(), period, new int[q.objectives().size()], false, false);
        p.dirty = true;
        return p;
    }

    public String quest() {
        return quest;
    }

    public String period() {
        return period;
    }

    public int count(int objective) {
        return objective < counts.length ? counts[objective] : 0;
    }

    /** Adds to an objective, capped at {@code max}. Returns true if the value changed. */
    boolean add(int objective, int amount, int max) {
        if (objective >= counts.length || counts[objective] >= max) {
            return false;
        }
        counts[objective] = Math.min(max, counts[objective] + amount);
        dirty = true;
        return true;
    }

    void complete(Quest q) {
        for (int i = 0; i < counts.length && i < q.objectives().size(); i++) {
            counts[i] = q.objectives().get(i).amount();
        }
        completed = true;
        dirty = true;
    }

    public boolean isCompleted() {
        return completed;
    }

    void markCompleted() {
        completed = true;
        dirty = true;
    }

    public boolean isClaimed() {
        return claimed;
    }

    void markClaimed() {
        claimed = true;
        dirty = true;
    }

    /** Starts a repeatable quest over. */
    void restart() {
        java.util.Arrays.fill(counts, 0);
        completed = false;
        claimed = false;
        dirty = true;
    }

    /** Sets an objective to a value (COLLECT counts what is in the inventory now). Returns true if it changed. */
    boolean set(int objective, int value) {
        if (objective >= counts.length || counts[objective] == value) {
            return false;
        }
        counts[objective] = Math.max(0, value);
        dirty = true;
        return true;
    }

    void markDirty() {
        dirty = true;
    }

    boolean isDirty() {
        return dirty;
    }

    void clean() {
        dirty = false;
    }

    /** Stored as "3,10,0". */
    String countsText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < counts.length; i++) {
            sb.append(i == 0 ? "" : ",").append(counts[i]);
        }
        return sb.toString();
    }

    static int[] parseCounts(String text, int size) {
        int[] out = new int[size];
        if (text == null || text.isBlank()) {
            return out;
        }
        String[] parts = text.split(",");
        for (int i = 0; i < parts.length && i < size; i++) {
            try {
                out[i] = Math.max(0, Integer.parseInt(parts[i].trim()));
            } catch (NumberFormatException ignored) {
                // keep 0
            }
        }
        return out;
    }
}
