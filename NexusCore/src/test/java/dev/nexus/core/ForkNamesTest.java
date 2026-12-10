package dev.nexus.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.nexus.core.integration.IntegrationService;
import org.junit.jupiter.api.Test;

/** The Nexus forks of Geyser and Floodgate keep working with integration detection. */
class ForkNamesTest {

    private static boolean knows(String known, String pluginName) {
        return IntegrationService.KNOWN.stream()
                .filter(k -> k.name().equals(known))
                .anyMatch(k -> k.pluginNames().contains(pluginName));
    }

    @Test
    void geyserForkIsDetected() {
        assertTrue(knows(IntegrationService.GEYSER, "NexusGeyser"));
        assertTrue(knows(IntegrationService.GEYSER, "Geyser-Spigot"));
    }

    @Test
    void floodgateForkIsDetected() {
        assertTrue(knows(IntegrationService.FLOODGATE, "NexusFloodgate"));
        assertTrue(knows(IntegrationService.FLOODGATE, "floodgate"));
    }
}
