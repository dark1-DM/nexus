package dev.nexus.scoreboard;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/** Everything layouts.yml defines, parsed once per reload. Immutable after construction. */
public final class LayoutSet {

    public static final LayoutSet EMPTY = new LayoutSet(Map.of(), Map.of());

    private final Map<String, Layout> layouts;
    private final Map<String, Animation> animations;
    private final List<Layout> byPriority;

    private LayoutSet(Map<String, Layout> layouts, Map<String, Animation> animations) {
        this.layouts = layouts;
        this.animations = animations;
        this.byPriority = layouts.values().stream()
                .sorted(Comparator.comparingInt(Layout::priority).reversed().thenComparing(Layout::id)).toList();
    }

    /** Reads the file; entries that make no sense are logged and skipped so one typo does not remove every board. */
    public static LayoutSet parse(ConfigurationSection root, Logger log) {
        Map<String, Animation> anims = new LinkedHashMap<>();
        ConfigurationSection as = root.getConfigurationSection("animations");
        if (as != null) {
            for (String name : as.getKeys(false)) {
                ConfigurationSection a = as.getConfigurationSection(name);
                List<String> frames = a == null ? List.of() : a.getStringList("frames");
                if (frames.isEmpty()) {
                    log.warning("Animation " + name + " has no frames, skipped.");
                    continue;
                }
                anims.put(name.toLowerCase(Locale.ROOT), new Animation(name, a.getInt("interval", 10), frames));
            }
        }
        Map<String, Layout> out = new LinkedHashMap<>();
        ConfigurationSection ls = root.getConfigurationSection("layouts");
        if (ls != null) {
            for (String id : ls.getKeys(false)) {
                ConfigurationSection l = ls.getConfigurationSection(id);
                if (l == null) {
                    continue;
                }
                Set<String> worlds = l.getStringList("worlds").stream().map(w -> w.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
                out.put(id.toLowerCase(Locale.ROOT), new Layout(id.toLowerCase(Locale.ROOT), l.getInt("priority", 0), worlds,
                        l.getString("permission", ""), textList(l, "title"), l.getInt("title-interval", 20),
                        l.getStringList("lines"), textList(l, "header"), textList(l, "footer")));
            }
        }
        return new LayoutSet(out, anims);
    }

    /** A key that may hold one string or a list of them. */
    private static List<String> textList(ConfigurationSection s, String key) {
        if (s.isList(key)) {
            return s.getStringList(key);
        }
        String one = s.getString(key);
        return one == null || one.isEmpty() ? List.of() : List.of(one);
    }

    public Layout get(String id) {
        return id == null ? null : layouts.get(id.toLowerCase(Locale.ROOT));
    }

    public List<Layout> all() {
        return byPriority;
    }

    public Animation animation(String name) {
        return animations.get(name.toLowerCase(Locale.ROOT));
    }

    public int size() {
        return layouts.size();
    }

    /** The layout a player gets: highest priority whose world and permission fit, else {@code fallback}. */
    public Layout select(Player player, String fallback) {
        String world = player.getWorld().getName();
        for (Layout l : byPriority) {
            if (l.matchesWorld(world) && (l.permission().isEmpty() || player.hasPermission(l.permission()))) {
                return l;
            }
        }
        return get(fallback);
    }

    public List<String> ids() {
        return new ArrayList<>(layouts.keySet());
    }
}
