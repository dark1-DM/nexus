package dev.nexus.loot;

import java.util.List;
import java.util.Map;

/**
 * A table.
 *
 * @param rolls        picks per roll
 * @param bonusPerLuck extra picks per point of luck (the fraction is a chance for one more)
 * @param guaranteed   entries always given (their weight is ignored)
 * @param pity         entry id to number of rolls without it after which it is forced
 * @param mode         how a group shares the result
 */
public record LootTable(String id, Range rolls, double bonusPerLuck, List<LootEntry> guaranteed, List<LootEntry> entries,
                        Map<String, Integer> pity, dev.nexus.loot.distribution.DistributionMode mode) {
    public LootTable {
        guaranteed = List.copyOf(guaranteed);
        entries = List.copyOf(entries);
        pity = Map.copyOf(pity);
    }
}
