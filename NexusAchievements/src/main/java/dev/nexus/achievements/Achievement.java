package dev.nexus.achievements;

import dev.nexus.core.progress.KeyFilter;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;

import java.util.List;

/** One achievement from achievements.yml. {@code title} is MiniMessage text a player can show in their profile; empty = none. */
public record Achievement(String id, String name, List<String> description, String category, Material icon, boolean hidden,
                          ProgressType type, KeyFilter keys, long amount, boolean ignorePlaced, List<String> requires,
                          String title, String badge, RewardBundle rewards, boolean announce) {
}
