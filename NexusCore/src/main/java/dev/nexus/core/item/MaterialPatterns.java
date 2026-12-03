package dev.nexus.core.item;

import org.bukkit.Material;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Material lists from config files. Entries are material names, may use {@code *} as a wildcard
 * ({@code "*_SWORD"}), and may name a group: {@code @blocks} (placeable blocks), {@code @items} (everything that is
 * not a block), {@code @edible}, {@code @records} (music discs).
 */
public final class MaterialPatterns {

    private MaterialPatterns() {
    }

    /** Expands the patterns; unknown names and patterns that match nothing are logged with {@code what} as context. */
    public static Set<Material> expand(List<String> patterns, Logger log, String what) {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String raw : patterns) {
            String p = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
            if (p.isEmpty()) {
                continue;
            }
            if (p.startsWith("@")) {
                if (!group(p.substring(1), out)) {
                    log.warning("Unknown material group in " + what + ": " + raw);
                }
                continue;
            }
            if (!p.contains("*")) {
                Material m = Material.matchMaterial(p);
                if (m == null) {
                    log.warning("Unknown material in " + what + ": " + raw);
                } else {
                    out.add(m);
                }
                continue;
            }
            String regex = "\\Q" + p.replace("*", "\\E.*\\Q") + "\\E";
            boolean any = false;
            for (Material m : Material.values()) {
                if (!m.isLegacy() && m.name().matches(regex)) {
                    out.add(m);
                    any = true;
                }
            }
            if (!any) {
                log.warning("Pattern in " + what + " matches no material: " + raw);
            }
        }
        return out;
    }

    private static boolean group(String name, Set<Material> out) {
        for (Material m : Material.values()) {
            if (m.isLegacy() || m.isAir()) {
                continue;
            }
            boolean match = switch (name) {
                case "BLOCKS" -> m.isBlock() && m.isItem();
                case "ITEMS" -> m.isItem() && !m.isBlock();
                case "EDIBLE" -> m.isEdible();
                case "RECORDS" -> m.name().startsWith("MUSIC_DISC_");
                default -> {
                    yield false;
                }
            };
            if (match) {
                out.add(m);
            }
        }
        return switch (name) {
            case "BLOCKS", "ITEMS", "EDIBLE", "RECORDS" -> true;
            default -> false;
        };
    }
}
