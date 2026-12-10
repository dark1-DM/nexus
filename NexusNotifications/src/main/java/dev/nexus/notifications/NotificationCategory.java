package dev.nexus.notifications;

import java.util.Set;

/**
 * A kind of notification players can switch on or off.
 *
 * @param id         lower-case id, letters digits and dashes
 * @param label      shown in the settings menu
 * @param channels   channels used for live delivery
 * @param priority   default priority
 * @param permission permission needed to receive it (null = everyone); staff categories use nexusnotifications.staff
 * @param forced     players cannot switch it off
 */
public record NotificationCategory(String id, String label, Set<Channel> channels, Priority priority,
                                   String permission, boolean forced) {
    public NotificationCategory {
        if (id == null || !id.matches("[a-z0-9][a-z0-9-]{0,31}")) {
            throw new IllegalArgumentException("category id must be lower-case letters, digits and dashes: " + id);
        }
        channels = Set.copyOf(channels);
    }
}
