package dev.nexus.world.region;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Regions are kept per server in {@code plugins/NexusWorld/regions/<world>.yml} (not in the shared database: on a
 * network every server has its own worlds, usually with the same names). Files are written atomically.
 */
public final class RegionStore {

    private final File dir;
    private final Logger log;

    public RegionStore(File dir, Logger log) {
        this.dir = dir;
        this.log = log;
    }

    public File dir() {
        return dir;
    }

    /** Reads every world file. */
    public Map<String, List<Region>> loadAll() {
        Map<String, List<Region>> out = new LinkedHashMap<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) {
            return out;
        }
        for (File f : files) {
            String world = f.getName().substring(0, f.getName().length() - 4);
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(f);
            } catch (IOException | InvalidConfigurationException e) {
                log.severe("Could not read " + f.getName() + " (its regions are not loaded): " + e.getMessage());
                continue;
            }
            out.put(world, read(world, yaml.getConfigurationSection("regions"), log));
        }
        return out;
    }

    public static List<Region> read(String world, ConfigurationSection regions, Logger log) {
        List<Region> out = new ArrayList<>();
        if (regions == null) {
            return out;
        }
        for (String id : regions.getKeys(false)) {
            ConfigurationSection s = regions.getConfigurationSection(id);
            if (s == null || Region.validId(id) == null) {
                log.warning("Skipped region '" + id + "' in " + world + ".yml: invalid id or entry");
                continue;
            }
            try {
                out.add(readRegion(world, id, s));
            } catch (RuntimeException e) {
                log.warning("Skipped region '" + id + "' in " + world + ".yml: " + e.getMessage());
            }
        }
        return out;
    }

    static Region readRegion(String world, String id, ConfigurationSection s) {
        String type = s.getString("type", "cuboid");
        Shape shape = switch (type) {
            case "global" -> new Shape.Global();
            case "polygon" -> {
                List<int[]> points = new ArrayList<>();
                for (String p : s.getStringList("points")) {
                    String[] xz = p.split(",");
                    points.add(new int[]{Integer.parseInt(xz[0].trim()), Integer.parseInt(xz[1].trim())});
                }
                yield Shape.Polygon.of(points, s.getInt("min-y"), s.getInt("max-y"));
            }
            default -> {
                List<Integer> min = s.getIntegerList("min");
                List<Integer> max = s.getIntegerList("max");
                if (min.size() != 3 || max.size() != 3) {
                    throw new IllegalArgumentException("min and max need three numbers");
                }
                yield Shape.Cuboid.of(min.get(0), min.get(1), min.get(2), max.get(0), max.get(1), max.get(2));
            }
        };
        Region r = new Region(id, world, shape);
        r.priority(s.getInt("priority", 0));
        r.parentId(s.getString("parent"));
        ConfigurationSection flags = s.getConfigurationSection("flags");
        if (flags != null) {
            for (String key : flags.getKeys(false)) {
                RegionFlag f = RegionFlag.of(key);
                String v = String.valueOf(flags.get(key)).toLowerCase(java.util.Locale.ROOT);
                if (f != null) {
                    r.flag(f, v.equals("allow") || v.equals("true"));
                }
            }
        }
        for (String u : s.getStringList("owners")) {
            r.ownersMutable().add(UUID.fromString(u));
        }
        for (String u : s.getStringList("members")) {
            r.membersMutable().add(UUID.fromString(u));
        }
        r.greeting(s.getString("greeting"));
        r.farewell(s.getString("farewell"));
        r.blockedCommands(s.getStringList("blocked-commands"));
        r.createdAt(s.getLong("created", System.currentTimeMillis()));
        r.createdBy(s.getString("created-by", ""));
        return r;
    }

    /** The YAML text of a world's file (built on the main thread; written with {@link #write}). */
    public static String serialize(List<Region> regions) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("NexusWorld regions of this world. Edit in game (/region) or here, then /region reload."));
        for (Region r : regions) {
            String p = "regions." + r.id() + ".";
            Shape shape = r.shape();
            yaml.set(p + "type", shape.type());
            if (shape instanceof Shape.Cuboid c) {
                yaml.set(p + "min", List.of(c.minX(), c.minY(), c.minZ()));
                yaml.set(p + "max", List.of(c.maxX(), c.maxY(), c.maxZ()));
            } else if (shape instanceof Shape.Polygon poly) {
                yaml.set(p + "points", poly.points().stream().map(pt -> pt[0] + "," + pt[1]).toList());
                yaml.set(p + "min-y", poly.minY());
                yaml.set(p + "max-y", poly.maxY());
            }
            yaml.set(p + "priority", r.priority());
            if (r.parentId() != null) {
                yaml.set(p + "parent", r.parentId());
            }
            r.flags().forEach((f, v) -> yaml.set(p + "flags." + f.key(), v ? "allow" : "deny"));
            if (!r.owners().isEmpty()) {
                yaml.set(p + "owners", r.owners().stream().map(UUID::toString).toList());
            }
            if (!r.members().isEmpty()) {
                yaml.set(p + "members", r.members().stream().map(UUID::toString).toList());
            }
            if (r.greeting() != null) {
                yaml.set(p + "greeting", r.greeting());
            }
            if (r.farewell() != null) {
                yaml.set(p + "farewell", r.farewell());
            }
            if (!r.blockedCommands().isEmpty()) {
                yaml.set(p + "blocked-commands", r.blockedCommands());
            }
            yaml.set(p + "created", r.createdAt());
            yaml.set(p + "created-by", r.createdBy());
        }
        return yaml.saveToString();
    }

    /** Writes a world's file atomically (temp file + move). Safe off the main thread. */
    public synchronized void write(String world, String text) throws IOException {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Could not create " + dir);
        }
        File target = new File(dir, world + ".yml");
        File tmp = new File(dir, world + ".yml.tmp");
        Files.writeString(tmp.toPath(), text, StandardCharsets.UTF_8);
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
