package dev.nexus.core.region;

/** A region as seen through {@link RegionProvider}. @since API 8 */
@dev.nexus.core.api.ApiStatus.Experimental
public record RegionInfo(String id, String world, int priority, String parent) {
}
