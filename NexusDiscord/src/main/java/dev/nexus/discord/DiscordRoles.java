package dev.nexus.discord;

import java.util.Set;

/**
 * Reads and changes a Discord member's roles in the main guild (Stage 5, role sync). Every call may block on Discord:
 * never call them on the main thread.
 */
public interface DiscordRoles {

    /** The ids of the member's roles; null when the member isn't in the guild (or Discord can't be reached). */
    Set<String> roles(String discordId);

    /** Adds a role. False when it failed (unknown role, missing bot permission, ...). */
    boolean add(String discordId, String roleId);

    boolean remove(String discordId, String roleId);
}
