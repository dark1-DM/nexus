package dev.nexus.core.checklist;

import org.bukkit.entity.Player;

import java.util.List;

/**
 * A source of things a player can do or collect today (a daily reward, finished quests, a vote, a job salary). Plugins register
 * one with the Bukkit services manager; NexusRewards collects every registered provider into one menu with one claim button.
 * <p>
 * Both methods run on the main thread and must answer from data that is already in memory.
 *
 * @since API 11
 */
public interface ChecklistProvider {

    /** Short id, unique among providers ("daily", "quests", ...). */
    String id();

    /** Position in the menu; lower comes first. */
    default int order() {
        return 100;
    }

    /** The lines this provider shows for the player. Empty when the plugin has nothing for them. */
    List<ChecklistEntry> entries(Player player);

    /**
     * Claims everything that is ready for the player. Called by the single claim button, so it must do the same as claiming each
     * ready entry by hand, and must not fail the whole call when one reward does not fit.
     */
    ChecklistClaim claimAll(Player player);
}
