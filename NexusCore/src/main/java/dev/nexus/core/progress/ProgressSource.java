package dev.nexus.core.progress;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * One "this action pays" line from a config list, shared by NexusSkills and NexusJobs:
 * <pre>
 * - { type: BLOCK_BREAK, targets: ["*_ORE"], xp: 10, money: 2.5 }
 * </pre>
 * {@code type} is a {@link ProgressType} name (or a plugin's own extra type, see {@link #parse}); {@code targets}
 * is a {@link KeyFilter} list; the numeric keys a plugin asks for ({@code xp}, {@code money}...) become
 * {@link #value(String)}. Options: {@code count-placed: true} also pays for blocks a player placed (default: no),
 * {@code per-amount: true/false} multiplies by the event's amount (default true for CRAFT, SMELT, DAMAGE_DEALT and
 * DAMAGE_TAKEN).
 *
 * @param type      the progress type name in upper case
 */
public record ProgressSource(String type, KeyFilter keys, Map<String, Double> values, boolean ignorePlaced, boolean perAmount) {

    /**
     * Reads one entry. {@code extraTypes} are type names the plugin handles itself (e.g. NexusJobs' EXPLORE).
     * Returns null (and logs why) when the entry is invalid or pays nothing.
     */
    public static ProgressSource parse(Map<?, ?> map, List<String> valueKeys, List<String> extraTypes, Logger log, String where) {
        String type = String.valueOf(map.get("type")).toUpperCase(Locale.ROOT);
        boolean known = extraTypes.contains(type);
        if (!known) {
            try {
                ProgressType.valueOf(type);
            } catch (IllegalArgumentException e) {
                log.warning(where + ": unknown type '" + map.get("type") + "'; skipped.");
                return null;
            }
        }
        Map<String, Double> values = new HashMap<>();
        boolean any = false;
        for (String key : valueKeys) {
            Object raw = map.get(key);
            if (raw == null) {
                continue;
            }
            double v;
            try {
                v = raw instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(raw));
            } catch (NumberFormatException e) {
                log.warning(where + ": '" + key + "' must be a number; skipped.");
                return null;
            }
            if (!Double.isFinite(v) || v < 0) {
                log.warning(where + ": '" + key + "' must be 0 or more; skipped.");
                return null;
            }
            values.put(key, v);
            any |= v > 0;
        }
        if (!any) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        Object targets = map.get("targets");
        if (targets instanceof Collection<?> c) {
            c.forEach(o -> keys.add(String.valueOf(o)));
        } else if (targets != null) {
            keys.add(String.valueOf(targets));
        }
        boolean ignorePlaced = !(map.get("count-placed") instanceof Boolean b && b);
        boolean perAmount = map.get("per-amount") instanceof Boolean b2 ? b2
                : type.equals("CRAFT") || type.equals("SMELT") || type.equals("DAMAGE_DEALT") || type.equals("DAMAGE_TAKEN");
        // EXPLORE targets are world names, not materials or entities: no "not a vanilla name" notes for them.
        Logger notes = type.equals("EXPLORE") ? null : log;
        return new ProgressSource(type, KeyFilter.parse(keys, notes, where + ".targets"), Map.copyOf(values), ignorePlaced, perAmount);
    }

    /** Reads a whole list (e.g. {@code sources:}), skipping invalid entries. */
    public static List<ProgressSource> parseList(List<Map<?, ?>> list, List<String> valueKeys, List<String> extraTypes,
                                                 Logger log, String where) {
        List<ProgressSource> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            ProgressSource s = parse(list.get(i), valueKeys, extraTypes, log, where + "[" + i + "]");
            if (s != null) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    public double value(String key) {
        return values.getOrDefault(key, 0.0);
    }

    /**
     * How many times this source pays for the event: 0 when it doesn't match (other type or key, or a placed block
     * it ignores), otherwise 1 or the event amount.
     */
    public int matches(NexusProgressEvent event) {
        return matches(event.type().name(), event.key(), event.amount(), event.playerPlaced());
    }

    public int matches(String eventType, String key, int amount, boolean playerPlaced) {
        if (!type.equals(eventType) || !keys.matches(key)) {
            return 0;
        }
        if (ignorePlaced && playerPlaced && (eventType.equals("BLOCK_BREAK") || eventType.equals("HARVEST"))) {
            return 0;
        }
        return perAmount ? Math.max(0, amount) : 1;
    }
}
