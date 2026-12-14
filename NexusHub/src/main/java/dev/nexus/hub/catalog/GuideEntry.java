package dev.nexus.hub.catalog;

import org.bukkit.Material;

import java.util.List;

/**
 * One line of the catalog: a plugin (or the special "getting started" page) with its icon, the command that opens
 * it and the guide text shown on its detail page.
 *
 * @param plugin     name of the plugin that has to be running for the entry to show; blank for pages that always show
 * @param command    command that opens the plugin's main menu, without the slash; blank when there is none
 * @param permission node a player needs to see the entry; blank for everybody
 */
public record GuideEntry(String id, String plugin, String category, Material icon, String name, String summary,
                         String command, String permission, List<String> what, List<String> how,
                         List<String> tips, List<String> needs) {

    /** First word of the open command, the one whose {@code help} sub-command lists the rest. */
    public String baseCommand() {
        int space = command.indexOf(' ');
        return space < 0 ? command : command.substring(0, space);
    }

    public boolean hasCommand() {
        return !command.isBlank();
    }
}
