package dev.nexus.loot;

import dev.nexus.core.reward.RewardBundle;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

/**
 * Rolls tables. No Bukkit access except what {@link Conditions} asks of the context's player, so the maths can be tested
 * without a server. Limits: nesting depth, picks per table and total entries per roll cap how much one roll can produce.
 */
public final class LootEngine {

    /** Remembers how many rolls a player went without an entry (pity). Implementations must be fast: they are called in a roll. */
    public interface Pity {
        int misses(String table, String entry);

        void set(String table, String entry, int misses);

        Pity NONE = new Pity() {
            @Override
            public int misses(String table, String entry) {
                return 0;
            }

            @Override
            public void set(String table, String entry, int misses) {
                // not tracked
            }
        };
    }

    private final Function<String, LootTable> tables;
    private final int maxDepth;
    private final int maxPicksPerTable;
    private final int maxEntriesPerRoll;

    public LootEngine(Function<String, LootTable> tables, int maxDepth, int maxPicksPerTable, int maxEntriesPerRoll) {
        this.tables = tables;
        this.maxDepth = Math.max(1, maxDepth);
        this.maxPicksPerTable = Math.max(1, maxPicksPerTable);
        this.maxEntriesPerRoll = Math.max(1, maxEntriesPerRoll);
    }

    public LootResult roll(LootTable table, LootContext ctx, Random random, Pity pity) {
        List<RewardBundle> parts = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        rollInto(table, ctx, random, pity, 1, parts, ids);
        return new LootResult(Bundles.merge(parts), List.copyOf(ids), false);
    }

    private void rollInto(LootTable table, LootContext ctx, Random random, Pity pity, int depth, List<RewardBundle> parts, List<String> ids) {
        if (depth > maxDepth) {
            return;
        }
        for (LootEntry g : table.guaranteed()) {
            if (g.conditions().test(ctx)) {
                add(g, ctx, random, pity, depth, parts, ids);
            }
        }
        int picks = table.rolls().roll(random);
        double bonus = table.bonusPerLuck() * ctx.luck();
        if (bonus > 0) {
            picks += (int) Math.floor(bonus);
            if (random.nextDouble() < bonus - Math.floor(bonus)) {
                picks++;
            }
        }
        picks = Math.min(picks, maxPicksPerTable);
        List<LootEntry> eligible = new ArrayList<>();
        for (LootEntry e : table.entries()) {
            if (e.conditions().test(ctx)) {
                eligible.add(e);
            }
        }
        for (int i = 0; i < picks && ids.size() < maxEntriesPerRoll; i++) {
            LootEntry forced = pityEntry(table, eligible, pity);
            LootEntry chosen = forced != null ? forced : pick(eligible, ctx.luck(), random);
            if (chosen == null) {
                continue;
            }
            add(chosen, ctx, random, pity, depth, parts, ids);
            // pity bookkeeping: every tracked entry missed this pick except the chosen one
            for (String tracked : table.pity().keySet()) {
                if (tracked.equals(chosen.id())) {
                    pity.set(table.id(), tracked, 0);
                } else if (eligible.stream().anyMatch(e -> e.id().equals(tracked))) {
                    pity.set(table.id(), tracked, pity.misses(table.id(), tracked) + 1);
                }
            }
        }
    }

    private static LootEntry pityEntry(LootTable table, List<LootEntry> eligible, Pity pity) {
        LootEntry best = null;
        int bestMisses = -1;
        for (var e : table.pity().entrySet()) {
            int misses = pity.misses(table.id(), e.getKey());
            if (misses >= e.getValue() && misses > bestMisses) {
                LootEntry entry = eligible.stream().filter(x -> x.id().equals(e.getKey())).findFirst().orElse(null);
                if (entry != null) {
                    best = entry;
                    bestMisses = misses;
                }
            }
        }
        return best;
    }

    private void add(LootEntry e, LootContext ctx, Random random, Pity pity, int depth, List<RewardBundle> parts, List<String> ids) {
        ids.add(e.id());
        if (e.nested() != null) {
            LootTable nested = tables.apply(e.nested());
            if (nested != null) {
                int n = e.count().roll(random);
                for (int i = 0; i < n && ids.size() < maxEntriesPerRoll; i++) {
                    rollInto(nested, ctx, random, pity, depth + 1, parts, ids);
                }
            }
            return;
        }
        parts.add(Bundles.scale(e.reward(), e.count().roll(random)));
    }

    static LootEntry pick(List<LootEntry> entries, double luck, Random random) {
        double total = 0;
        for (LootEntry e : entries) {
            total += e.weightFor(luck);
        }
        if (total <= 0) {
            return null;
        }
        double r = random.nextDouble() * total;
        for (LootEntry e : entries) {
            r -= e.weightFor(luck);
            if (r < 0) {
                return e;
            }
        }
        return entries.getLast();
    }

    /** The chance of each eligible entry per pick, in percent, in table order. */
    public static List<java.util.Map.Entry<LootEntry, Double>> chances(LootTable table, LootContext ctx) {
        List<LootEntry> eligible = table.entries().stream().filter(e -> e.conditions().test(ctx)).toList();
        double total = eligible.stream().mapToDouble(e -> e.weightFor(ctx.luck())).sum();
        List<java.util.Map.Entry<LootEntry, Double>> out = new ArrayList<>();
        for (LootEntry e : eligible) {
            out.add(java.util.Map.entry(e, total <= 0 ? 0.0 : e.weightFor(ctx.luck()) / total * 100.0));
        }
        return out;
    }
}
