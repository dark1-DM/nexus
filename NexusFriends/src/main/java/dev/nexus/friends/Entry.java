package dev.nexus.friends;

import java.util.UUID;

/** One row of a friend, request or block list. */
public record Entry(UUID id, String name, long at) {
}
