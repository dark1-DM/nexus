package dev.nexus.seasons;

import java.util.Map;

/**
 * One season of the cycle.
 *
 * @param id         lower-case id
 * @param display    shown to players (MiniMessage)
 * @param modifiers  named multipliers other plugins read, e.g. {@code crop-growth: 1.2}
 * @param rainBias   1.0 = vanilla; below 1 rain is cancelled with probability (1 - bias); above 1 rain may start on its own
 */
public record Season(String id, String display, Map<String, Double> modifiers, double rainBias, String description) {
    public Season {
        modifiers = Map.copyOf(modifiers);
    }
}
