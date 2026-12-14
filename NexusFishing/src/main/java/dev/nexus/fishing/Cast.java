package dev.nexus.fishing;

import java.util.Set;

/** What the picker knows about one catch. */
public record Cast(String biome, boolean saltWater, boolean night, boolean raining, String season, int depth, String bait, double luck,
                   boolean rareBoostApplies, double rareBoost, Set<String> regions) {
}
