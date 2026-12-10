package dev.nexus.notifications;

/**
 * A stored notification. {@code text} is already safe MiniMessage: the plugin's template with every value escaped.
 *
 * @param id       database id (0 before it is stored)
 * @param count    how many times it was coalesced (1 = once)
 * @param delivered shown live or on join
 */
public record Notification(long id, java.util.UUID recipient, String category, String text, Priority priority,
                           long createdAt, long readAt, int count, boolean delivered) {

    public boolean unread() {
        return readAt == 0;
    }
}
