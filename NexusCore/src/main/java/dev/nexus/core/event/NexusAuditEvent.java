package dev.nexus.core.event;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * Fired on the main thread after an admin action was written to NexusCore's admin log (API 4). Secrets are already
 * masked. NexusDiscord uses it for staff notifications. {@code actor} is null for the console.
 */
public final class NexusAuditEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID actor;
    private final String actorName;
    private final String plugin;
    private final String action;
    private final String target;
    private final String details;

    public NexusAuditEvent(UUID actor, String actorName, String plugin, String action, String target, String details) {
        this.actor = actor;
        this.actorName = actorName;
        this.plugin = plugin;
        this.action = action;
        this.target = target;
        this.details = details;
    }

    public UUID getActor() {
        return actor;
    }

    public String getActorName() {
        return actorName;
    }

    public String getPlugin() {
        return plugin;
    }

    public String getAction() {
        return action;
    }

    public String getTarget() {
        return target;
    }

    public String getDetails() {
        return details;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
