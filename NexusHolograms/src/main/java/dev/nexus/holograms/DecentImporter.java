package dev.nexus.holograms;

import dev.nexus.core.util.StoredLocation;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * One-off import of DecentHolograms files ({@code plugins/DecentHolograms/holograms/*.yml}). Only the first page is
 * taken. {@code #ICON:} lines become item lines, everything else becomes text. The files are only read.
 */
public final class DecentImporter {

    public record Outcome(int imported, List<String> skipped) {
    }

    private DecentImporter() {
    }

    public static Outcome run(File dataFolderOfDecent, HologramService service) {
        File dir = new File(dataFolderOfDecent, "holograms");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        List<String> skipped = new ArrayList<>();
        int imported = 0;
        if (files == null) {
            return new Outcome(0, skipped);
        }
        for (File f : files) {
            String name = f.getName().substring(0, f.getName().length() - 4);
            Hologram h = read(name, YamlConfiguration.loadConfiguration(f), skipped);
            if (h == null) {
                continue;
            }
            HologramService.Result r = service.add(h);
            if (r == HologramService.Result.OK) {
                imported++;
            } else {
                skipped.add(name + " (" + r.name().toLowerCase() + ")");
            }
        }
        return new Outcome(imported, skipped);
    }

    static Hologram read(String name, ConfigurationSection yaml, List<String> skipped) {
        String loc = yaml.getString("location", "");
        String[] p = loc.split(":");
        if (p.length < 4) {
            skipped.add(name + " (no location)");
            return null;
        }
        try {
            Hologram h = new Hologram(name, new StoredLocation(p[0], Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                    Double.parseDouble(p[3]), 0f, 0f));
            h.enabled(yaml.getBoolean("enabled", true));
            h.permission(yaml.getString("permission", ""));
            h.viewDistance(yaml.getDouble("display-range", 48));
            List<?> pages = yaml.getList("pages");
            if (pages == null || pages.isEmpty() || !(pages.getFirst() instanceof java.util.Map<?, ?> page)) {
                skipped.add(name + " (no pages)");
                return null;
            }
            Object lines = page.get("lines");
            if (lines instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof java.util.Map<?, ?> m && m.get("content") != null) {
                        h.lines().add(convert(String.valueOf(m.get("content"))));
                    }
                }
            }
            if (h.lines().isEmpty()) {
                skipped.add(name + " (no lines)");
                return null;
            }
            return h;
        } catch (NumberFormatException e) {
            skipped.add(name + " (bad location)");
            return null;
        }
    }

    static Line convert(String content) {
        String c = content.trim();
        if (c.regionMatches(true, 0, "#ICON:", 0, 6)) {
            String item = c.substring(6).trim();
            int colon = item.indexOf(':');
            return Line.item(colon > 0 ? item.substring(0, colon) : item);
        }
        if (c.regionMatches(true, 0, "#HEAD:", 0, 6)) {
            return Line.item("head:" + c.substring(6).trim());
        }
        return Line.text(c);
    }
}
