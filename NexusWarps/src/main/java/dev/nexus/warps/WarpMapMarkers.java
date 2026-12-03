package dev.nexus.warps;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.integration.MapMarkerService;
import dev.nexus.core.integration.MapMarkerService.Marker;

import java.util.ArrayList;
import java.util.List;

/** Puts public warps on the web map (BlueMap) as points; see the {@code bluemap} section in config.yml. */
final class WarpMapMarkers {

    static final String SET_ID = "nexus-warps";

    private WarpMapMarkers() {
    }

    static void register(NexusWarps plugin) {
        ConfigFile config = plugin.settingsFile();
        plugin.nexus().maps().register(plugin, SET_ID, config.getString("bluemap.label", "Warps"),
                config.getBoolean("bluemap.default-hidden", false), () -> markers(plugin));
    }

    private static List<Marker> markers(NexusWarps plugin) {
        ConfigFile config = plugin.settingsFile();
        List<Marker> out = new ArrayList<>();
        if (!config.getBoolean("bluemap.enabled", true)) {
            return out;
        }
        boolean playerWarps = config.getBoolean("bluemap.player-warps", true);
        boolean permissionWarps = config.getBoolean("bluemap.permission-warps", false);
        for (Warp w : plugin.warps().all()) {
            if (!w.isPublic() || (!w.isServerWarp() && !playerWarps)
                    || (!permissionWarps && w.permission() != null && !w.permission().isBlank())) {
                continue;
            }
            String detail = "<b>" + MapMarkerService.html(w.name()) + "</b>"
                    + (w.description() == null || w.description().isBlank() ? "" : "<br>" + MapMarkerService.html(w.description()))
                    + (w.isServerWarp() ? "" : "<br>" + MapMarkerService.html(config.getString("bluemap.owner-prefix", "By ")
                    + w.ownerName()))
                    + "<br><i>/warp " + MapMarkerService.html(w.name()) + "</i>";
            out.add(Marker.point("warp-" + w.key(), w.location().world(), w.name(), detail,
                    w.location().x(), w.location().y(), w.location().z()));
        }
        return out;
    }
}
