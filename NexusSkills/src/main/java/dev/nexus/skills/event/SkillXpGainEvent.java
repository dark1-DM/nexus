package dev.nexus.skills.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired on the main thread before a player gets NexusSkills XP. Other plugins (NexusOrigins, add-ons) may change the
 * amount or cancel it. {@code reason} is the progress type (e.g. {@code BLOCK_BREAK}) or {@code COMMAND}/{@code API}.
 */
public final class SkillXpGainEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String skill;
    private final String reason;
    private double amount;
    private boolean cancelled;

    public SkillXpGainEvent(Player player, String skill, double amount, String reason) {
        this.player = player;
        this.skill = skill;
        this.amount = amount;
        this.reason = reason;
    }

    public Player getPlayer() {
        return player;
    }

    public String getSkill() {
        return skill;
    }

    public String getReason() {
        return reason;
    }

    public double getAmount() {
        return amount;
    }

    public void setAmount(double amount) {
        this.amount = Double.isFinite(amount) ? Math.max(0, amount) : 0;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
