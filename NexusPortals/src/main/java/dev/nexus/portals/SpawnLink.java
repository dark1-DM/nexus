package dev.nexus.portals;

import dev.nexus.spawn.NexusSpawn;
import dev.nexus.spawn.Spawn;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** The only code that touches NexusSpawn classes, so NexusPortals loads without it. */
final class SpawnLink {

    private SpawnLink() {
    }

    static boolean available(Plugin plugin) {
        Plugin p = plugin.getServer().getPluginManager().getPlugin("NexusSpawn");
        // the name is checked first so the NexusSpawn class is only touched when that plugin is really installed
        return p != null && p.isEnabled() && p instanceof NexusSpawn;
    }

    /** The named spawn, or null. */
    static Location spawn(Plugin plugin, String name) {
        if (!available(plugin)) {
            return null;
        }
        Spawn s = ((NexusSpawn) plugin.getServer().getPluginManager().getPlugin("NexusSpawn")).spawns().get(name);
        return s == null ? null : s.location().toLocation();
    }

    /** The spawn NexusSpawn links to {@code world}, or null when none is linked. */
    static Location worldSpawn(Plugin plugin, String world, Player player) {
        if (!available(plugin)) {
            return null;
        }
        var spawns = ((NexusSpawn) plugin.getServer().getPluginManager().getPlugin("NexusSpawn")).spawns();
        String linked = spawns.worldSpawnNames().get(world.toLowerCase(java.util.Locale.ROOT));
        Spawn s = linked == null ? null : spawns.get(linked);
        return s == null ? null : s.location().toLocation();
    }

    static java.util.List<String> names(Plugin plugin) {
        return available(plugin) ? ((NexusSpawn) plugin.getServer().getPluginManager().getPlugin("NexusSpawn")).spawns().all().stream()
                .map(Spawn::name).toList() : java.util.List.of();
    }
}
