package dev.nexus.core.progress;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Lets any plugin report progress that Core cannot see (a dungeon floor cleared, a boss killed, a contract
 * delivered). Skills, Jobs and Quests receive it as {@link ProgressType#CUSTOM} with the id as key.
 *
 * @since API 10
 */
public final class CustomProgress {

    private CustomProgress() {
    }

    /** Fires the event. Safe from any thread; always runs the listeners on the thread you call from. */
    public static NexusProgressEvent fire(Player player, String id, int amount, Location location) {
        if (id == null || !id.matches("[A-Za-z0-9_.:/-]{1,80}")) {
            throw new IllegalArgumentException("custom progress id must be 1 to 80 characters of letters, digits and _.:/-");
        }
        if (amount < 1) {
            throw new IllegalArgumentException("amount must be at least 1");
        }
        NexusProgressEvent e = new NexusProgressEvent(player, ProgressType.CUSTOM, id.toUpperCase(java.util.Locale.ROOT),
                amount, location == null ? player.getLocation() : location, false, null);
        Bukkit.getPluginManager().callEvent(e);
        return e;
    }
}
