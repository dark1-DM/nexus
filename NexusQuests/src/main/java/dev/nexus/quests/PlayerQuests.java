package dev.nexus.quests;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Loaded quest data of one player: current period keys, assigned daily/weekly quests, progress, how often each quest
 * was completed and the player's quest XP.
 */
public final class PlayerQuests {

    /** Completions of one quest. */
    public static final class Stat {
        int completions;
        long lastCompleted;
        boolean dirty;

        public int completions() {
            return completions;
        }

        public long lastCompleted() {
            return lastCompleted;
        }
    }

    String dailyKey;
    String weeklyKey;
    final List<String> daily = new ArrayList<>();
    final List<String> weekly = new ArrayList<>();
    final Map<String, QuestProgress> progress = new HashMap<>();
    final Map<String, Stat> stats = new HashMap<>();
    long xp;
    boolean xpDirty;

    static String key(String quest, String period) {
        return quest + "|" + period;
    }

    public List<String> assigned(QuestCategory c) {
        return c == QuestCategory.DAILY ? List.copyOf(daily) : c == QuestCategory.WEEKLY ? List.copyOf(weekly) : List.of();
    }

    public QuestProgress get(String quest, String period) {
        return progress.get(key(quest, period));
    }

    public int completions(String quest) {
        Stat s = stats.get(quest);
        return s == null ? 0 : s.completions;
    }

    public long lastCompleted(String quest) {
        Stat s = stats.get(quest);
        return s == null ? 0 : s.lastCompleted;
    }

    public int totalCompletions() {
        int n = 0;
        for (Stat s : stats.values()) {
            n += s.completions;
        }
        return n;
    }

    public long xp() {
        return xp;
    }

    Stat stat(String quest) {
        return stats.computeIfAbsent(quest, k -> new Stat());
    }

    List<QuestProgress> dirty() {
        List<QuestProgress> out = new ArrayList<>();
        for (QuestProgress p : progress.values()) {
            if (p.isDirty()) {
                out.add(p);
            }
        }
        return out;
    }
}
