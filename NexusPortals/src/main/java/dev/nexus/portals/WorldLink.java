package dev.nexus.portals;

import dev.nexus.world.NexusWorld;
import dev.nexus.world.region.Region;
import dev.nexus.world.region.Shape;
import org.bukkit.plugin.Plugin;

import java.util.Optional;

/** The only code that touches NexusWorld classes: reads the bounds of a NexusWorld region. */
final class WorldLink {

    private WorldLink() {
    }

    static boolean available(Plugin plugin) {
        Plugin p = plugin.getServer().getPluginManager().getPlugin("NexusWorld");
        // the name is checked first so the NexusWorld class is only touched when that plugin is really installed
        return p != null && p.isEnabled() && p instanceof NexusWorld;
    }

    /** The bounding box {@code {x1,y1,z1,x2,y2,z2}} of the region, or empty (unknown region, global region, no NexusWorld). */
    static Optional<int[]> box(Plugin plugin, String world, String regionId) {
        if (!available(plugin)) {
            return Optional.empty();
        }
        Optional<Region> region = ((NexusWorld) plugin.getServer().getPluginManager().getPlugin("NexusWorld")).regions().get(world, regionId);
        if (region.isEmpty() || region.get().isGlobal()) {
            return Optional.empty();
        }
        Shape s = region.get().shape();
        return Optional.of(new int[]{s.minX(), s.minY(), s.minZ(), s.maxX(), s.maxY(), s.maxZ()});
    }
}
