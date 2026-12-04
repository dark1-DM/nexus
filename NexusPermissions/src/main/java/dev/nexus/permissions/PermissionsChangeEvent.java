package dev.nexus.permissions;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired on the main thread after permission data changed and was applied to online players, whether the change was
 * made on this server or arrived from another server of the network.
 */
public final class PermissionsChangeEvent extends Event {

    public enum Kind { GROUP, USER, TRACK, ALL }

    private static final HandlerList HANDLERS = new HandlerList();

    private final Kind kind;
    private final String target;
    private final boolean remote;

    public PermissionsChangeEvent(Kind kind, String target, boolean remote) {
        this.kind = kind;
        this.target = target;
        this.remote = remote;
    }

    public Kind kind() {
        return kind;
    }

    /** Group or track name, user UUID, or "*" for everything. */
    public String target() {
        return target;
    }

    /** True when the change was made on another server. */
    public boolean remote() {
        return remote;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
