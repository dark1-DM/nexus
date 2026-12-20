package dev.nexus.fishing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A running tournament: how it scores and who has what. */
public final class Tournament {

    public enum Scoring {
        COUNT, WEIGHT, BIGGEST, POINTS;

        public static Scoring parse(String s) {
            try {
                return valueOf(s.toUpperCase(Locale.ROOT));
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    public static final class Score {
        public double value;
        public int catches;
    }

    public final long id;
    public final Scoring scoring;
    public final long startedAt;
    public final long endsAt;
    private final Map<UUID, Score> scores = new ConcurrentHashMap<>();

    public Tournament(long id, Scoring scoring, long startedAt, long endsAt) {
        this.id = id;
        this.scoring = scoring;
        this.startedAt = startedAt;
        this.endsAt = endsAt;
    }

    public Score scoreOf(UUID player) {
        return scores.computeIfAbsent(player, k -> new Score());
    }

    public void load(UUID player, double value, int catches) {
        Score s = scoreOf(player);
        s.value = value;
        s.catches = catches;
    }

    /** Adds one catch and returns the player's new score. */
    public synchronized Score add(UUID player, double kg, Rarity rarity) {
        Score s = scoreOf(player);
        s.catches++;
        switch (scoring) {
            case COUNT -> s.value += 1;
            case WEIGHT -> s.value += kg;
            case BIGGEST -> s.value = Math.max(s.value, kg);
            case POINTS -> s.value += rarity.points();
        }
        return s;
    }

    public List<Map.Entry<UUID, Score>> standings() {
        List<Map.Entry<UUID, Score>> list = new ArrayList<>(scores.entrySet());
        list.sort(Comparator.comparingDouble((Map.Entry<UUID, Score> e) -> e.getValue().value).reversed().thenComparing(e -> e.getKey().toString()));
        return list;
    }
}
