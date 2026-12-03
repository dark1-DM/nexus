package dev.nexus.crates;

import dev.nexus.core.reward.RewardBundle;
import org.bukkit.inventory.ItemStack;

/**
 * One prize in a crate.
 *
 * @param name      display name (MiniMessage)
 * @param weight    relative chance; chance = weight / sum of all weights in the crate
 * @param rarity    id of an entry under {@code rarities} in config.yml
 * @param icon      item shown in the preview and the opening animation
 * @param broadcast tell the whole server when someone wins it
 */
public record CrateReward(String id, String name, double weight, String rarity, ItemStack icon, boolean broadcast,
                          RewardBundle rewards) {

    public ItemStack iconCopy() {
        return icon.clone();
    }
}
