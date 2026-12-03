package dev.nexus.claims;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.integration.MapMarkerService;
import dev.nexus.core.integration.MapMarkerService.Marker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Claims on the web map (BlueMap) as coloured areas; see the {@code bluemap} section in config.yml. A claim's chunks
 * are merged into rectangles row by row, so a square claim is one shape however many chunks it has.
 */
final class ClaimMapMarkers {

    private ClaimMapMarkers() {
    }

    static void register(NexusClaims plugin) {
        ConfigFile config = plugin.settingsFile();
        plugin.nexus().maps().register(plugin, "nexus-claims", config.getString("bluemap.label", "Claims"),
                config.getBoolean("bluemap.default-hidden", false), () -> markers(plugin));
    }

    private static List<Marker> markers(NexusClaims plugin) {
        ConfigFile config = plugin.settingsFile();
        List<Marker> out = new ArrayList<>();
        if (!config.getBoolean("bluemap.enabled", true)) {
            return out;
        }
        double y = config.getDouble("bluemap.height", 64);
        boolean serverClaims = config.getBoolean("bluemap.server-claims", true);
        for (Claim c : plugin.claims().all()) {
            if (c.isServerClaim() && !serverClaims) {
                continue;
            }
            String owner = plugin.ownerName(c);
            String prefix = c.isServerClaim() ? "bluemap.server-" : "bluemap.";
            String label = config.getString("bluemap.label-format", "<claim> (<owner>)")
                    .replace("<claim>", c.name()).replace("<owner>", owner);
            String detail = "<b>" + MapMarkerService.html(c.name()) + "</b><br>"
                    + MapMarkerService.html(config.getString("bluemap.owner-prefix", "Owner: ") + owner) + "<br>"
                    + MapMarkerService.html(config.getString("bluemap.chunks-prefix", "Chunks: ") + c.chunks().size());
            out.add(Marker.area("claim-" + c.id(), c.world(), label, detail, y, rectangles(c),
                    config.getString(prefix + "line-color", c.isServerClaim() ? "#4F8CFF" : "#7F5AF0"),
                    config.getString(prefix + "fill-color", c.isServerClaim() ? "rgba(79,140,255,0.2)" : "rgba(127,90,240,0.2)")));
        }
        return out;
    }

    /** Chunks merged into rectangles: runs along x per row, then equal runs on following rows joined. */
    static List<double[]> rectangles(Claim c) {
        Map<Integer, List<Integer>> rows = new TreeMap<>();
        for (ChunkPos p : c.chunks()) {
            rows.computeIfAbsent(p.z(), z -> new ArrayList<>()).add(p.x());
        }
        // runs per row: {x1, x2}
        Map<Integer, List<int[]>> runs = new TreeMap<>();
        for (Map.Entry<Integer, List<Integer>> e : rows.entrySet()) {
            List<Integer> xs = e.getValue();
            xs.sort(Integer::compare);
            List<int[]> list = new ArrayList<>();
            int start = xs.getFirst();
            int prev = start;
            for (int i = 1; i < xs.size(); i++) {
                if (xs.get(i) != prev + 1) {
                    list.add(new int[]{start, prev});
                    start = xs.get(i);
                }
                prev = xs.get(i);
            }
            list.add(new int[]{start, prev});
            runs.put(e.getKey(), list);
        }
        // join identical runs on consecutive rows: {x1, z1, x2, z2} in chunks
        List<int[]> open = new ArrayList<>();
        List<int[]> done = new ArrayList<>();
        Integer lastZ = null;
        for (Map.Entry<Integer, List<int[]>> e : runs.entrySet()) {
            int z = e.getKey();
            List<int[]> next = new ArrayList<>();
            for (int[] run : e.getValue()) {
                int[] match = null;
                if (lastZ != null && lastZ == z - 1) {
                    for (int[] o : open) {
                        if (o[0] == run[0] && o[2] == run[1]) {
                            match = o;
                            break;
                        }
                    }
                }
                if (match != null) {
                    open.remove(match);
                    match[3] = z;
                    next.add(match);
                } else {
                    next.add(new int[]{run[0], z, run[1], z});
                }
            }
            done.addAll(open);
            open = next;
            lastZ = z;
        }
        done.addAll(open);
        List<double[]> out = new ArrayList<>();
        for (int[] r : done) {
            out.add(new double[]{r[0] * 16, r[1] * 16, r[2] * 16 + 16, r[3] * 16 + 16});
        }
        return out;
    }
}
