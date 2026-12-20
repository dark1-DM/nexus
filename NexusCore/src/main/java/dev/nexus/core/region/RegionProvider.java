package dev.nexus.core.region;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;

/**
 * Admin regions (NexusWorld) as other Nexus plugins see them. NexusWorld installs the provider with
 * {@link RegionService#setProvider}; plugins call {@code Nexus.api().regions()} and never import NexusWorld classes.
 * Main thread only. Flags are named in lower case: {@code build}, {@code break}, {@code interact}, {@code containers},
 * {@code pvp}, {@code mob-spawning}, {@code hostile-mobs}, {@code explosions}, {@code fire}, {@code entry},
 * {@code exit}, {@code fly}, {@code damage}, {@code hunger}.
 *
 * @since API 8
 */
@dev.nexus.core.api.ApiStatus.Experimental
public interface RegionProvider {

    /** Plugin name, for messages and logs. */
    String name();

    /** The regions at a location, highest priority first (parents follow their children). */
    List<RegionInfo> regionsAt(Location location);

    /**
     * The resolved value of a state flag at a location: the highest-priority region that sets it (or inherits it from
     * a parent) wins. Empty when no region there sets it. When {@code player} is given, region members and owners are
     * allowed for build, break, interact and containers, and players with {@code nexusworld.bypass} always are.
     */
    Optional<Boolean> state(Location location, String flag, Player player);

    /** Id of a region that touches the block area (all heights), or null when there is none. */
    String overlap(World world, int minX, int minZ, int maxX, int maxZ);

    /** Whether a region with this id exists in the world. */
    boolean exists(String world, String id);

    /** Creates a cuboid region if no region has that id yet (used by migrations). Returns true when it was created. */
    boolean define(RegionSpec spec);

    /** Deletes a region this plugin defined earlier; false when there is no such region or the provider cannot delete. */
    default boolean remove(String world, String id) {
        return false;
    }
}
