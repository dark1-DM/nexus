package dev.nexus.loot;

import dev.nexus.core.reward.RewardBundle;

import java.util.List;

/** What a roll produced: the combined bundle and which entries it came from (in order, nested ones included). */
public record LootResult(RewardBundle bundle, List<String> entries, boolean replayed) {

    public static final LootResult EMPTY = new LootResult(RewardBundle.EMPTY, List.of(), false);

    public boolean isEmpty() {
        return bundle.isEmpty();
    }
}
