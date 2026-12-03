package dev.nexus.spawn;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.integration.MapMarkerService;
import dev.nexus.core.integration.MapMarkerService.Marker;

import java.util.ArrayList;
import java.util.List;

/** Puts spawns on the web map (BlueMap); see the {@code bluemap} section in config.yml. */
final class SpawnMapMarkers {

    private SpawnMapMarkers() {
    }

    static void register(NexusSpawn plugin) {
        ConfigFile config = plugin.settingsFile();
        plugin.nexus().maps().register(plugin, "nexus-spawns", config.getString("bluemap.label", "Spawns"),
                config.getBoolean("bluemap.default-hidden", false), () -> markers(plugin));
    }

    private static List<Marker> markers(NexusSpawn plugin) {
        ConfigFile config = plugin.settingsFile();
        List<Marker> out = new ArrayList<>();
        if (!config.getBoolean("bluemap.enabled", true)) {
            return out;
        }
        boolean permissionSpawns = config.getBoolean("bluemap.permission-spawns", false);
        for (Spawn s : plugin.spawns().all()) {
            if (!permissionSpawns && s.permission() != null && !s.permission().isBlank()) {
                continue;
            }
            String label = s.name().equals(plugin.spawns().mainName())
                    ? config.getString("bluemap.main-label", "Spawn") : s.name();
            out.add(Marker.point("spawn-" + s.name(), s.location().world(), label,
                    "<b>" + MapMarkerService.html(label) + "</b><br><i>/spawn</i>",
                    s.location().x(), s.location().y(), s.location().z()));
        }
        return out;
    }
}
