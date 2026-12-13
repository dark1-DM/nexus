package dev.nexus.portals;

import org.bukkit.plugin.Plugin;

import java.util.List;

/** Public face for the two soft links, which keep their dependency classes out of the classes that always load. */
public final class SpawnAccess {

    private SpawnAccess() {
    }

    static boolean available(Plugin plugin) {
        return SpawnLink.available(plugin);
    }

    static boolean worldAvailable(Plugin plugin) {
        return WorldLink.available(plugin);
    }

    static int[] regionBox(Plugin plugin, String world, String region) {
        return WorldLink.box(plugin, world, region).orElse(null);
    }

    static List<String> spawnNames(Plugin plugin) {
        return SpawnLink.names(plugin);
    }
}
