package dev.nexus.core.progress;

import dev.nexus.core.item.MaterialPatterns;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Which {@link NexusProgressEvent#key() keys} something counts for, written in config as a list such as
 * {@code ["*_ORE", "ANCIENT_DEBRIS", "@edible", "ZOMBIE"]}. Used by NexusSkills, NexusJobs and NexusQuests so every
 * plugin reads these lists the same way.
 * <ul>
 *   <li>An empty list (or {@code "*"}) matches everything.</li>
 *   <li>Material names, entity type names and any other key are matched exactly (case does not matter).</li>
 *   <li>{@code *} is a wildcard: {@code "*_LOG"}, {@code "RAW_*"}, {@code "*ZOMBIE*"}.</li>
 *   <li>{@code @blocks @items @edible @records} are material groups ({@link MaterialPatterns}).</li>
 * </ul>
 * Entries that are neither a material, an entity type, a pattern that matches one, nor a group are logged once
 * (they may still be valid keys for another plugin, such as a MythicMobs mob id, so they are kept).
 */
public final class KeyFilter {

    public static final KeyFilter ANY = new KeyFilter(true, Set.of(), List.of(), "*");

    private final boolean any;
    private final Set<String> exact;
    private final List<Pattern> patterns;
    private final String text;

    private KeyFilter(boolean any, Set<String> exact, List<Pattern> patterns, String text) {
        this.any = any;
        this.exact = exact;
        this.patterns = patterns;
        this.text = text;
    }

    public static KeyFilter parse(List<String> entries, Logger log, String where) {
        if (entries == null || entries.isEmpty()) {
            return ANY;
        }
        Set<String> exact = new HashSet<>();
        List<Pattern> patterns = new ArrayList<>();
        for (String raw : entries) {
            String e = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
            if (e.isEmpty()) {
                continue;
            }
            if (e.equals("*")) {
                return ANY;
            }
            if (e.startsWith("@")) {
                Set<Material> group = MaterialPatterns.expand(List.of(e), log, where);
                group.forEach(m -> exact.add(m.name()));
                continue;
            }
            if (e.contains("*")) {
                patterns.add(Pattern.compile("\\Q" + e.replace("*", "\\E.*\\Q") + "\\E"));
                continue;
            }
            if (log != null && Material.matchMaterial(e) == null && !isEntity(e)) {
                log.info("Note: '" + raw + "' in " + where + " is not a vanilla material or entity type; it only matches"
                        + " keys from other plugins with exactly that name.");
            }
            exact.add(e);
        }
        return new KeyFilter(false, Set.copyOf(exact), List.copyOf(patterns), String.join(", ", entries));
    }

    private static boolean isEntity(String name) {
        try {
            EntityType.valueOf(name);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public boolean matches(String key) {
        if (any) {
            return true;
        }
        if (key == null) {
            return false;
        }
        String k = key.toUpperCase(Locale.ROOT);
        if (exact.contains(k)) {
            return true;
        }
        for (Pattern p : patterns) {
            if (p.matcher(k).matches()) {
                return true;
            }
        }
        return false;
    }

    public boolean matchesAnything() {
        return any;
    }

    @Override
    public String toString() {
        return text;
    }
}
