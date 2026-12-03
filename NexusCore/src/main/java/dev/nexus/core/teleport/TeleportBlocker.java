package dev.nexus.core.teleport;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Lets a plugin veto teleports (for example NexusCombat while a player is combat-tagged).
 * Returning a non-null message key/text blocks the teleport.
 */
@FunctionalInterface
public interface TeleportBlocker {

    /**
     * @return {@code null} to allow, or a reason shown to the player (MiniMessage/legacy text) to block
     */
    String check(Player player, Location destination, TeleportRequest request);
}
