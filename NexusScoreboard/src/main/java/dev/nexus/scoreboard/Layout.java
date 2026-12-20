package dev.nexus.scoreboard;

import java.util.List;
import java.util.Set;

/** One scoreboard layout from layouts.yml. */
public record Layout(String id, int priority, Set<String> worlds, String permission, List<String> titleFrames, int titleInterval,
                     List<String> lines, List<String> header, List<String> footer) {

    public Layout {
        worlds = Set.copyOf(worlds);
        permission = permission == null ? "" : permission;
        titleFrames = List.copyOf(titleFrames);
        titleInterval = Math.max(1, titleInterval);
        lines = List.copyOf(lines);
        header = List.copyOf(header);
        footer = List.copyOf(footer);
    }

    public boolean matchesWorld(String world) {
        return worlds.isEmpty() || worlds.contains(world.toLowerCase(java.util.Locale.ROOT));
    }

    public String title(long clock) {
        if (titleFrames.isEmpty()) {
            return "";
        }
        return titleFrames.get((int) ((clock / titleInterval) % titleFrames.size()));
    }
}
