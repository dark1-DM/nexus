package dev.nexus.spawn;

import dev.nexus.core.util.StoredLocation;

/**
 * A named spawn point.
 *
 * @param permission needed to use it ({@code ""} = everyone)
 * @param priority   /spawn picks the usable spawn with the highest priority
 */
public record Spawn(String name, StoredLocation location, String permission, int priority) {
}
