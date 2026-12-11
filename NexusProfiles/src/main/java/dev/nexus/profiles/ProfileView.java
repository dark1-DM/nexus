package dev.nexus.profiles;

import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * What a viewer is allowed to see of one player. When {@code allowed} is false only the name is filled and {@code reason} says why
 * ({@code private}, {@code friends-only} or {@code blocked}). {@code friends} and {@code achievements*} are -1 when the plugin
 * that owns them is not installed.
 */
public record ProfileView(UUID id, String name, boolean allowed, String reason, String bio, Privacy privacy, String title, String badge,
                          int achievementsDone, int achievementsTotal, int friends, long playtimeSeconds, long firstJoin, long lastSeen,
                          boolean online, boolean bedrock, List<ItemStack> showcase, boolean canAddFriend) {

    public static ProfileView denied(UUID id, String name, String reason) {
        return new ProfileView(id, name, false, reason, "", Privacy.PRIVATE, "", "", -1, -1, -1, 0, 0, 0, false, false, List.of(), false);
    }
}
