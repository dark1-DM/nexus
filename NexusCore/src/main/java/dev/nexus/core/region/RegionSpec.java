package dev.nexus.core.region;

import java.util.Map;

/**
 * A cuboid region to create through {@link RegionProvider#define}. Corners are inclusive block coordinates.
 * {@code flags} maps flag names (see {@link RegionProvider}) to allow (true) or deny (false).
 *
 * @since API 8
 */
@dev.nexus.core.api.ApiStatus.Experimental
public record RegionSpec(String id, String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                         int priority, Map<String, Boolean> flags, String greeting, String farewell, String createdBy) {
}
