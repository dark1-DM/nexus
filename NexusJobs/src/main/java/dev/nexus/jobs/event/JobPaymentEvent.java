package dev.nexus.jobs.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * Fired (main thread) before a job pays money and job XP for an action, after multipliers and before daily limits.
 * Other plugins may change both amounts or cancel the payment. {@code action} is the progress type name
 * (e.g. BLOCK_BREAK, EXPLORE) or SALARY.
 */
public final class JobPaymentEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String job;
    private final String action;
    private double money;
    private double xp;
    private boolean cancelled;

    public JobPaymentEvent(Player player, String job, String action, double money, double xp) {
        super(player);
        this.job = job;
        this.action = action;
        this.money = money;
        this.xp = xp;
    }

    public String getJob() {
        return job;
    }

    public String getAction() {
        return action;
    }

    public double getMoney() {
        return money;
    }

    public void setMoney(double money) {
        this.money = Math.max(0, money);
    }

    public double getXp() {
        return xp;
    }

    public void setXp(double xp) {
        this.xp = Math.max(0, xp);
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
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
