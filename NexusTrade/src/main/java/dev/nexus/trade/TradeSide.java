package dev.nexus.trade;

import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** One player's half of a trade: what they offer and whether they accepted. */
public final class TradeSide {

    private final UUID id;
    private final String name;
    private final Map<Integer, ItemStack> items = new LinkedHashMap<>();
    private double money;
    private boolean ready;
    private boolean typing;

    TradeSide(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    /** Inventory storage slot to the stack offered (the amount is what will be given). */
    public Map<Integer, ItemStack> items() {
        return items;
    }

    public double money() {
        return money;
    }

    void money(double money) {
        this.money = money;
    }

    public boolean ready() {
        return ready;
    }

    void ready(boolean ready) {
        this.ready = ready;
    }

    /** True while the player types an amount in chat (the menu is closed for that, which must not cancel the trade). */
    public boolean typing() {
        return typing;
    }

    void typing(boolean typing) {
        this.typing = typing;
    }

    /** For the trade menu: marks that a chat prompt is open so closing the menu does not cancel the trade. */
    public void typingFlag(boolean typing) {
        this.typing = typing;
    }

    public boolean isEmpty() {
        return items.isEmpty() && money <= 0;
    }
}
