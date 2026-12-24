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

    /** The texts a search looks through: name, summary, plugin, command, category name and the guide. */
    public String[] searchFields(String categoryName) {
        List<String> fields = new java.util.ArrayList<>(List.of(name, summary, plugin, command, categoryName));
        fields.addAll(what);
        fields.addAll(how);
        return fields.toArray(String[]::new);
    }

    /** True when every word of {@code query} appears in {@link #searchFields}, ignoring case. */
    public boolean matches(String query, String categoryName) {
        StringBuilder all = new StringBuilder();
        for (String f : searchFields(categoryName)) {
            all.append(' ').append(f.toLowerCase(java.util.Locale.ROOT));
        }
        for (String word : query.toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
            if (!word.isEmpty() && !all.toString().contains(word)) {
                return false;
            }
        }
        return true;
    }
}
