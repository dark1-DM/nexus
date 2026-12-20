package dev.nexus.core.checklist;

import org.bukkit.Material;

import java.util.List;

/**
 * One line of the daily checklist.
 *
 * @param id    stable id inside its provider
 * @param name  MiniMessage text
 * @param lore  MiniMessage lines shown under the name
 * @param money money that claiming it pays (0 when it pays items only); shown, and used for the streak bonus
 */
public record ChecklistEntry(String id, String name, Material icon, State state, List<String> lore, double money) {

    /** What the player can do with the entry right now. */
    public enum State {
        /** Can be claimed now. */
        READY,
        /** Needs something first (a vote, a finished quest) or a wait. */
        WAITING,
        /** Already claimed for this period. */
        DONE
    }

    public ChecklistEntry {
        lore = List.copyOf(lore);
    }
}
