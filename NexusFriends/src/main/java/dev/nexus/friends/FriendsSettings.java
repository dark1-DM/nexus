package dev.nexus.friends;

import dev.nexus.core.config.ConfigFile;

/** Values from config.yml. */
public record FriendsSettings(int maxFriends, int maxPendingIncoming, int requestExpireDays, boolean notifyJoin, boolean allowRequestsDefault) {

    public static FriendsSettings from(ConfigFile f) {
        return new FriendsSettings(Math.max(1, f.getInt("max-friends", 100)), Math.max(1, f.getInt("max-pending-requests", 20)),
                Math.max(1, f.getInt("request-expire-days", 7)), f.getBoolean("notify-join", true), f.getBoolean("allow-requests", true));
    }
}
