package dev.nexus.discord;

import java.util.UUID;

/** Discord account links (from DiscordSRV). Both calls may block: never call them on the main thread. */
public interface AccountLinks {

    /** The linked Discord name, or null when the player has not linked an account. */
    String linkedName(UUID player);

    /** The linked Discord user id, or null. */
    default String linkedId(UUID player) {
        return null;
    }

    /** Role access for role sync, or null when this link source can't do it. */
    default DiscordRoles roles() {
        return null;
    }

    /** The Minecraft account linked to a Discord user id, or null. */
    UUID linkedUuid(String discordId);
}
