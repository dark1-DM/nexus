package dev.nexus.core.player;

import java.util.UUID;

/** Stored profile of a player, online or offline. */
public record PlayerRecord(UUID uuid, String name, long firstJoin, long lastSeen, long playtimeSeconds, boolean bedrock) {
}
