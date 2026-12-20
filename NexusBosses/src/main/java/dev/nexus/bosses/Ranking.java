package dev.nexus.bosses;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Turns a damage ledger into ranks and reward tables, applying the anti-leech rules. No server calls, so it can be tested alone. */
public final class Ranking {

    private Ranking() {
    }

    public enum Reason { OK, SHARED, TOO_LITTLE_DAMAGE, TOO_LITTLE_SHARE, TOO_LITTLE_PRESENCE, INACTIVE }

    /**
     * @param rank   1 and up for players who earned a place; 0 for party-shared and refused players
     * @param table  reward table id; empty when the player gets nothing
     * @param reason why the player is or is not rewarded
     */
    public record Entry(UUID player, String name, double damage, int presenceSeconds, int rank, String table, Reason reason) {
        public boolean rewarded() {
            return !table.isBlank() && (reason == Reason.OK || reason == Reason.SHARED);
        }
    }

    /**
     * @param damage        damage per player
     * @param presence      seconds each player spent inside the arena
     * @param lastHitAgo    seconds since each player's last hit on the boss at the moment it died
     * @param partyOf       the party of each player, when they are in one
     * @param names         display names
     * @param presentAtDeath players inside the arena when the boss died (used for party sharing)
     */
    public static List<Entry> build(BossDefinition def, Map<UUID, Double> damage, Map<UUID, Integer> presence, Map<UUID, Integer> lastHitAgo,
                                    Map<UUID, UUID> partyOf, Map<UUID, String> names, Set<UUID> presentAtDeath) {
        BossDefinition.AntiLeech rules = def.antiLeech();
        double total = damage.values().stream().mapToDouble(Double::doubleValue).sum();
        Map<UUID, Reason> verdict = new LinkedHashMap<>();
        for (Map.Entry<UUID, Double> e : damage.entrySet()) {
            UUID id = e.getKey();
            double d = e.getValue();
            Reason r = Reason.OK;
            if (d < rules.minDamage() || d <= 0) {
                r = Reason.TOO_LITTLE_DAMAGE;
            } else if (total > 0 && d / total < rules.minShare()) {
                r = Reason.TOO_LITTLE_SHARE;
            } else if (presence.getOrDefault(id, 0) < rules.minPresenceSeconds()) {
                r = Reason.TOO_LITTLE_PRESENCE;
            } else if (rules.activeWindowSeconds() > 0 && lastHitAgo.getOrDefault(id, Integer.MAX_VALUE) > rules.activeWindowSeconds()) {
                r = Reason.INACTIVE;
            }
            verdict.put(id, r);
        }
        List<UUID> earned = verdict.entrySet().stream().filter(e -> e.getValue() == Reason.OK).map(Map.Entry::getKey)
                .sorted(Comparator.<UUID>comparingDouble(id -> damage.get(id)).reversed().thenComparing(UUID::compareTo)).toList();
        List<Entry> out = new ArrayList<>();
        int rank = 1;
        Set<UUID> earnedParties = new java.util.HashSet<>();
        for (UUID id : earned) {
            out.add(new Entry(id, names.getOrDefault(id, id.toString()), damage.get(id), presence.getOrDefault(id, 0), rank,
                    def.rewards().tableFor(rank), Reason.OK));
            rank++;
            UUID party = partyOf.get(id);
            if (party != null) {
                earnedParties.add(party);
            }
        }
        List<UUID> others = new ArrayList<>(verdict.keySet());
        others.removeAll(earned);
        for (UUID party : earnedParties) {
            for (Map.Entry<UUID, UUID> m : partyOf.entrySet()) {
                if (m.getValue().equals(party) && !damage.containsKey(m.getKey()) && !others.contains(m.getKey())) {
                    others.add(m.getKey());
                }
            }
        }
        for (UUID id : others) {
            UUID party = partyOf.get(id);
            boolean shared = def.rewards().partyShare() && party != null && earnedParties.contains(party)
                    && presentAtDeath.contains(id) && presence.getOrDefault(id, 0) >= rules.minPresenceSeconds();
            Reason why = shared ? Reason.SHARED : verdict.getOrDefault(id, Reason.TOO_LITTLE_DAMAGE);
            out.add(new Entry(id, names.getOrDefault(id, id.toString()), damage.getOrDefault(id, 0.0), presence.getOrDefault(id, 0), 0,
                    shared ? def.rewards().participation() : "", why));
        }
        return out;
    }
}
