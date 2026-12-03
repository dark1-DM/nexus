package dev.nexus.core.progress;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * One shared "the player did something worth progress" event. NexusCore fires it once per action, at MONITOR
 * priority and only for actions no protection plugin cancelled. NexusSkills, NexusJobs and NexusQuests all listen
 * to this event instead of the raw Bukkit events, so an action is counted the same way everywhere and only once.
 * <p>
 * {@link #playerPlaced()} is true when a broken block had been placed by a player (tracked per chunk), so systems
 * can refuse XP or money for place-and-break farming.
 */
public final class NexusProgressEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final ProgressType type;
    private final String key;
    private final int amount;
    private final Location location;
    private final boolean playerPlaced;
    private final Event source;

    public NexusProgressEvent(Player player, ProgressType type, String key, int amount, Location location,
                              boolean playerPlaced, Event source) {
        super(!org.bukkit.Bukkit.isPrimaryThread());
        this.player = player;
        this.type = type;
        this.key = key;
        this.amount = amount;
        this.location = location;
        this.playerPlaced = playerPlaced;
        this.source = source;
    }

    public Player player() {
        return player;
    }

    public ProgressType type() {
        return type;
    }

    /** Material or entity type name in upper case, e.g. {@code DIAMOND_ORE} or {@code ZOMBIE}. */
    public String key() {
        return key;
    }

    public int amount() {
        return amount;
    }

    public Location location() {
        return location;
    }

    /** For BLOCK_BREAK/HARVEST: the block had been placed by a player. */
    public boolean playerPlaced() {
        return playerPlaced;
    }

    /** The Bukkit event this came from (read-only use; it has already been decided). */
    public Event source() {
        return source;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
