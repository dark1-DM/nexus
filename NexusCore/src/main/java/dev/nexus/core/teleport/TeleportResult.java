package dev.nexus.core.teleport;

/** Outcome of a {@link TeleportService} request. */
public enum TeleportResult {
    /** The player was teleported. */
    SUCCESS,
    /** The player moved during the warm-up. */
    CANCELLED_MOVE,
    /** The player took damage during the warm-up. */
    CANCELLED_DAMAGE,
    /** A newer teleport request replaced this one. */
    REPLACED,
    /** Cancelled by a plugin (blocker or {@link dev.nexus.core.event.NexusTeleportEvent}). */
    BLOCKED,
    /** The destination failed the safety check. */
    UNSAFE,
    /** The player went offline before teleporting. */
    PLAYER_OFFLINE,
    /** Teleport was cancelled explicitly through {@link TeleportService#cancel}. */
    CANCELLED,
    /** The server refused the teleport (e.g. world not loaded). */
    FAILED
}
