package dev.nexus.loot.distribution;

import dev.nexus.core.reward.RewardBundle;
import dev.nexus.loot.Bundles;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Splits one rolled bundle between players. Items are handed out one by one; money and xp are split equally; commands,
 * messages and permission rewards go to the first player only so they run once. Pure functions: nothing touches Bukkit.
 */
public final class Distributor {

    private Distributor() {
    }

    /** Items in turn, starting at {@code startIndex} of {@code players}. Returns the shares and the index to continue from next time. */
    public record RoundRobin(Map<UUID, RewardBundle> shares, int nextIndex) {
    }

    public static RoundRobin roundRobin(RewardBundle bundle, List<UUID> players, int startIndex) {
        if (players.isEmpty()) {
            return new RoundRobin(Map.of(), 0);
        }
        Map<UUID, List<RewardBundle>> parts = new LinkedHashMap<>();
        players.forEach(p -> parts.put(p, new ArrayList<>()));
        int idx = Math.floorMod(startIndex, players.size());
        for (RewardBundle item : Bundles.splitItems(bundle)) {
            parts.get(players.get(idx)).add(item);
            idx = (idx + 1) % players.size();
        }
        addShared(parts, bundle, players);
        return new RoundRobin(merge(parts), idx);
    }

    /** Players sorted by damage, highest first, get the items in that order (cycling when there are more items than players). */
    public static Map<UUID, RewardBundle> damageRanked(RewardBundle bundle, Map<UUID, Double> damage) {
        List<UUID> ranked = new ArrayList<>(damage.keySet());
        ranked.sort(Comparator.comparingDouble((UUID u) -> damage.get(u)).reversed().thenComparing(UUID::toString));
        if (ranked.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<RewardBundle>> parts = new LinkedHashMap<>();
        ranked.forEach(p -> parts.put(p, new ArrayList<>()));
        int i = 0;
        for (RewardBundle item : Bundles.splitItems(bundle)) {
            parts.get(ranked.get(i % ranked.size())).add(item);
            i++;
        }
        addShared(parts, bundle, ranked);
        return merge(parts);
    }

    private static void addShared(Map<UUID, List<RewardBundle>> parts, RewardBundle bundle, List<UUID> players) {
        RewardBundle rest = Bundles.withoutItems(bundle);
        int n = players.size();
        for (int i = 0; i < n; i++) {
            double money = Math.floor(rest.money() / n * 100) / 100.0;
            int levels = rest.xpLevels() / n;
            int points = rest.xpPoints() / n;
            boolean first = i == 0;
            parts.get(players.get(i)).add(new RewardBundle(List.of(), money, levels, points,
                    first ? rest.commands() : List.of(), first ? rest.playerCommands() : List.of(),
                    first ? rest.messages() : List.of(), first ? rest.broadcast() : List.of(),
                    first ? rest.permissions() : List.of()));
        }
    }

    private static Map<UUID, RewardBundle> merge(Map<UUID, List<RewardBundle>> parts) {
        Map<UUID, RewardBundle> out = new LinkedHashMap<>();
        parts.forEach((k, v) -> {
            RewardBundle b = Bundles.merge(v);
            if (!b.isEmpty()) {
                out.put(k, b);
            }
        });
        return out;
    }
}
