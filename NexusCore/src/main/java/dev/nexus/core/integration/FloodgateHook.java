package dev.nexus.core.integration;

import org.geysermc.floodgate.api.FloodgateApi;

import java.util.UUID;

/** Floodgate access. Only loaded when Floodgate is installed. */
final class FloodgateHook {

    private FloodgateHook() {
    }

    static boolean isBedrock(UUID uuid) {
        FloodgateApi api = FloodgateApi.getInstance();
        return api != null && api.isFloodgatePlayer(uuid);
    }
}
