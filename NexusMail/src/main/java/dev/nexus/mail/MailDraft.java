package dev.nexus.mail;

import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** A mail being written in the compose menu. Attached items are remembered by inventory slot. */
public final class MailDraft {

    private UUID recipient;
    private String recipientName;
    private String message = "";
    private double money;
    private final Map<Integer, ItemStack> items = new LinkedHashMap<>();

    public UUID recipient() {
        return recipient;
    }

    public String recipientName() {
        return recipientName;
    }

    public void recipient(UUID id, String name) {
        this.recipient = id;
        this.recipientName = name;
    }

    public String message() {
        return message;
    }

    public void message(String text) {
        this.message = text == null ? "" : text;
    }

    public double money() {
        return money;
    }

    public void money(double amount) {
        this.money = Math.max(0, amount);
    }

    /** Inventory slot to attached stack (the amount is the amount that will be taken). */
    public Map<Integer, ItemStack> items() {
        return items;
    }

    public boolean isEmpty() {
        return message.isBlank() && money <= 0 && items.isEmpty();
    }

    public void clear() {
        message = "";
        money = 0;
        items.clear();
    }
}
