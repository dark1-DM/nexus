package dev.nexus.claims;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Which blocks and items need which trust level, from config.yml {@code protection}. Entries are material names and
 * may use {@code *} as a wildcard, e.g. {@code *_HOE} or {@code *_SPAWN_EGG}.
 */
public record ProtectionRules(Set<Material> alwaysAllowed, Set<Material> buildBlocks, Set<Material> containerBlocks,
                              Set<Material> buildItems, boolean protectAnimals, boolean protectVillagers,
                              boolean crossBorderLiquids, boolean crossBorderPistons,
                              long denyMessageCooldownMillis) {

    public static ProtectionRules from(ConfigFile c, Logger log) {
        return new ProtectionRules(
                materials(c.getStringList("protection.always-allowed-blocks"), log),
                materials(c.getStringList("protection.build-blocks"), log),
                materials(c.getStringList("protection.container-blocks"), log),
                materials(c.getStringList("protection.build-items"), log),
                c.getBoolean("protection.animals", true),
                c.getBoolean("protection.villagers", true),
                c.getBoolean("protection.block-liquids-across-borders", true),
                c.getBoolean("protection.block-pistons-across-borders", true),
                Math.max(0, c.getLong("protection.deny-message-cooldown-ms", 1500)));
    }

    /** Expands names with {@code *} wildcards into materials; unknown names are logged. */
    public static Set<Material> materials(List<String> patterns, Logger log) {
        return dev.nexus.core.item.MaterialPatterns.expand(patterns, log, "protection settings");
    }
}
