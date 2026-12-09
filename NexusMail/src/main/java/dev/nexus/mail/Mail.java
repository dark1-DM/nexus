package dev.nexus.mail;

import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/** One mail in somebody's inbox. {@code sender} is null for mail from the server itself. */
public final class Mail {

    private final long id;
    private final UUID recipient;
    private final UUID sender;
    private final String senderName;
    private final String message;
    private final double money;
    private final List<ItemStack> items;
    private final long sentAt;
    private final long expiresAt;
    private final boolean returned;
    private long readAt;
    private boolean claimed;

    public Mail(long id, UUID recipient, UUID sender, String senderName, String message, double money, List<ItemStack> items,
                long sentAt, long expiresAt, long readAt, boolean claimed, boolean returned) {
        this.id = id;
        this.recipient = recipient;
        this.sender = sender;
        this.senderName = senderName;
        this.message = message;
        this.money = money;
        this.items = List.copyOf(items);
        this.sentAt = sentAt;
        this.expiresAt = expiresAt;
        this.readAt = readAt;
        this.claimed = claimed;
        this.returned = returned;
    }

    public long id() {
        return id;
    }

    public UUID recipient() {
        return recipient;
    }

    public UUID sender() {
        return sender;
    }

    public String senderName() {
        return senderName;
    }

    public String message() {
        return message;
    }

    public double money() {
        return money;
    }

    public List<ItemStack> items() {
        return items;
    }

    public long sentAt() {
        return sentAt;
    }

    public long expiresAt() {
        return expiresAt;
    }

    public long readAt() {
        return readAt;
    }

    public boolean claimed() {
        return claimed;
    }

    public boolean returned() {
        return returned;
    }

    public boolean unread() {
        return readAt == 0;
    }

    public boolean hasAttachments() {
        return money > 0 || !items.isEmpty();
    }

    /** Attachments that can still be collected. */
    public boolean hasUnclaimed() {
        return hasAttachments() && !claimed;
    }

    void markRead(long time) {
        this.readAt = time;
    }

    void markClaimed() {
        this.claimed = true;
    }

    void unclaim() {
        this.claimed = false;
    }
}
