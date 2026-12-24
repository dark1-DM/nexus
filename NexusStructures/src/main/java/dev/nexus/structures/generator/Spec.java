package dev.nexus.structures.generator;

import org.bukkit.Material;

import java.util.List;

/**
 * One setting of a generator: a whole number between two bounds, or one of a fixed list of words. The menu and the command
 * both read their buttons and checks from these.
 */
public record Spec(String key, String label, Material icon, int min, int max, int step, String defaultValue, List<String> choices) {

    public static Spec number(String key, String label, Material icon, int min, int max, int step, int def) {
        if (def < min || def > max) {
            throw new IllegalArgumentException(key + ": default " + def + " is outside " + min + ".." + max);
        }
        return new Spec(key, label, icon, min, max, step, String.valueOf(def), List.of());
    }

    public static Spec choice(String key, String label, Material icon, String def, List<String> choices) {
        if (!choices.contains(def)) {
            throw new IllegalArgumentException(key + ": default " + def + " is not one of " + choices);
        }
        return new Spec(key, label, icon, 0, 0, 0, def, List.copyOf(choices));
    }

    public boolean isNumber() {
        return choices.isEmpty();
    }

    /** The value one click away: up or down by {@code steps} steps for a number (kept inside the bounds), around the list for a choice. */
    public String shifted(String current, int steps) {
        if (isNumber()) {
            int v;
            try {
                v = Integer.parseInt(current);
            } catch (NumberFormatException e) {
                v = Integer.parseInt(defaultValue);
            }
            return String.valueOf(Math.max(min, Math.min(max, v + steps * step)));
        }
        int at = Math.max(0, choices.indexOf(current));
        return choices.get(((at + steps) % choices.size() + choices.size()) % choices.size());
    }
}
