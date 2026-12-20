package dev.nexus.leaderboards;

import java.util.UUID;

/** One row of a ranking. {@code id} is a player id, or the guild id for guild rankings. */
public record Entry(UUID id, String name, double value) {
}
