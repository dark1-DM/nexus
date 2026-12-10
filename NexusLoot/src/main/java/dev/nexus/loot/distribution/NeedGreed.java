package dev.nexus.loot.distribution;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

/**
 * One need/greed vote on one item. Need beats greed; among the same choice the highest random roll (1-100) wins;
 * everyone passing means nobody wins. A player who has not voted when the vote closes counts as passing.
 */
public final class NeedGreed {

    public enum Choice { NEED, GREED, PASS }

    public record Outcome(UUID winner, Choice choice, int roll) {
    }

    private final Map<UUID, Choice> votes = new LinkedHashMap<>();
    private final List<UUID> participants;

    public NeedGreed(List<UUID> participants) {
        this.participants = List.copyOf(participants);
    }

    /** Records a vote; false when the player is not part of it or already voted. */
    public synchronized boolean vote(UUID player, Choice choice) {
        if (!participants.contains(player) || votes.containsKey(player)) {
            return false;
        }
        votes.put(player, choice);
        return true;
    }

    public synchronized boolean complete() {
        return votes.size() >= participants.size();
    }

    public synchronized boolean voted(UUID player) {
        return votes.containsKey(player);
    }

    /** Decides the winner; call once the vote is complete or timed out. */
    public synchronized Optional<Outcome> resolve(Random random) {
        for (Choice level : new Choice[]{Choice.NEED, Choice.GREED}) {
            List<UUID> in = new ArrayList<>();
            for (UUID p : participants) {
                if (votes.get(p) == level) {
                    in.add(p);
                }
            }
            if (!in.isEmpty()) {
                UUID best = null;
                int bestRoll = 0;
                for (UUID p : in) {
                    int r = 1 + random.nextInt(100);
                    if (r > bestRoll) {
                        best = p;
                        bestRoll = r;
                    }
                }
                return Optional.of(new Outcome(best, level, bestRoll));
            }
        }
        return Optional.empty();
    }
}
