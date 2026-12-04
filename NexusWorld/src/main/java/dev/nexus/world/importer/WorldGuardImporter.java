package dev.nexus.world.importer;

import dev.nexus.world.region.Region;
import dev.nexus.world.region.RegionFlag;
import dev.nexus.world.region.RegionBuilder;
import dev.nexus.world.region.Shape;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reads WorldGuard's region files ({@code plugins/WorldGuard/worlds/<world>/regions.yml}, the default YAML storage)
 * without WorldGuard running. Cuboid, poly2d and global regions with priority, parent, owners/members (UUIDs),
 * greeting/farewell, blocked-cmds and the flags NexusWorld knows are copied; other flags are counted as skipped.
 */
public final class WorldGuardImporter {

    /** What was read from one world. */
    public record WorldResult(String world, List<Region> regions, int skippedRegions, int skippedFlags) {
    }

    private final Logger log;

    public WorldGuardImporter(Logger log) {
        this.log = log;
    }

    /** Reads every world under {@code worldGuardFolder/worlds}. */
    public List<WorldResult> read(File worldGuardFolder) {
        List<WorldResult> out = new ArrayList<>();
        File[] worlds = new File(worldGuardFolder, "worlds").listFiles(File::isDirectory);
        if (worlds == null) {
            return out;
        }
        for (File dir : worlds) {
            File file = new File(dir, "regions.yml");
            if (!file.isFile()) {
                continue;
            }
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                log.warning("Could not read " + file + ": " + e.getMessage());
                continue;
            }
            out.add(readWorld(dir.getName(), yaml.getConfigurationSection("regions")));
        }
        return out;
    }

    public WorldResult readWorld(String world, ConfigurationSection regions) {
        List<Region> list = new ArrayList<>();
        int skippedRegions = 0;
        int skippedFlags = 0;
        if (regions == null) {
            return new WorldResult(world, list, 0, 0);
        }
        for (String rawId : regions.getKeys(false)) {
            ConfigurationSection s = regions.getConfigurationSection(rawId);
            String id = Region.validId(rawId);
            if (s == null || id == null) {
                skippedRegions++;
                continue;
            }
            Shape shape;
            try {
                shape = shape(id, s);
            } catch (RuntimeException e) {
                log.warning("WorldGuard region " + world + "/" + rawId + " skipped: " + e.getMessage());
                skippedRegions++;
                continue;
            }
            if (shape == null) {
                skippedRegions++;
                continue;
            }
            Region r = RegionBuilder.create(id, world, shape, s.getInt("priority", 0), "WorldGuard import");
            ConfigurationSection flags = s.getConfigurationSection("flags");
            if (flags != null) {
                for (String key : flags.getKeys(false)) {
                    if (!applyFlag(r, key.toLowerCase(Locale.ROOT), flags.get(key))) {
                        skippedFlags++;
                    }
                }
            }
            RegionBuilder.people(r, uuids(s.getConfigurationSection("owners")), true);
            RegionBuilder.people(r, uuids(s.getConfigurationSection("members")), false);
            if (s.getString("parent") != null) {
                RegionBuilder.parentId(r, s.getString("parent").toLowerCase(Locale.ROOT));
            }
            list.add(r);
        }
        return new WorldResult(world, list, skippedRegions, skippedFlags);
    }

    private static Shape shape(String id, ConfigurationSection s) {
        String type = s.getString("type", "cuboid").toLowerCase(Locale.ROOT);
        if (id.equals(Region.GLOBAL) || type.equals("global")) {
            return new Shape.Global();
        }
        if (type.equals("poly2d")) {
            List<int[]> points = new ArrayList<>();
            for (Map<?, ?> p : s.getMapList("points")) {
                points.add(new int[]{num(p.get("x")), num(p.get("z"))});
            }
            return Shape.Polygon.of(points, s.getInt("min-y"), s.getInt("max-y"));
        }
        if (type.equals("cuboid")) {
            ConfigurationSection min = s.getConfigurationSection("min");
            ConfigurationSection max = s.getConfigurationSection("max");
            if (min == null || max == null) {
                throw new IllegalArgumentException("cuboid without min/max");
            }
            return Shape.Cuboid.of((int) Math.floor(min.getDouble("x")), (int) Math.floor(min.getDouble("y")),
                    (int) Math.floor(min.getDouble("z")), (int) Math.floor(max.getDouble("x")),
                    (int) Math.floor(max.getDouble("y")), (int) Math.floor(max.getDouble("z")));
        }
        return null;
    }

    private static int num(Object o) {
        return o instanceof Number n ? (int) Math.floor(n.doubleValue()) : Integer.parseInt(String.valueOf(o));
    }

    private static List<UUID> uuids(ConfigurationSection s) {
        List<UUID> out = new ArrayList<>();
        if (s == null) {
            return out;
        }
        for (String u : s.getStringList("unique-ids")) {
            try {
                out.add(UUID.fromString(u));
            } catch (IllegalArgumentException ignored) {
                // not a UUID
            }
        }
        return out;
    }

    /** Copies one WorldGuard flag; false when NexusWorld has no equivalent. */
    static boolean applyFlag(Region r, String key, Object value) {
        String v = String.valueOf(value).toLowerCase(Locale.ROOT);
        Boolean state = v.equals("allow") ? Boolean.TRUE : v.equals("deny") ? Boolean.FALSE : null;
        switch (key) {
            case "greeting", "greeting-title" -> {
                RegionBuilder.greeting(r, String.valueOf(value));
                return true;
            }
            case "farewell", "farewell-title" -> {
                RegionBuilder.farewell(r, String.valueOf(value));
                return true;
            }
            case "blocked-cmds" -> {
                List<String> cmds = new ArrayList<>();
                if (value instanceof List<?> list) {
                    list.forEach(o -> cmds.add(String.valueOf(o)));
                }
                RegionBuilder.blocked(r, cmds);
                return true;
            }
            case "build" -> {
                if (state == null) {
                    return false;
                }
                RegionBuilder.flag(r, RegionFlag.BUILD, state);
                RegionBuilder.flag(r, RegionFlag.BREAK, state);
                return true;
            }
            case "invincible" -> {
                if (state == null) {
                    return false;
                }
                RegionBuilder.flag(r, RegionFlag.DAMAGE, !state);
                return true;
            }
            case "creeper-explosion", "tnt", "other-explosion" -> {
                if (state == null) {
                    return false;
                }
                if (!state || r.flags().get(RegionFlag.EXPLOSIONS) == null) {
                    RegionBuilder.flag(r, RegionFlag.EXPLOSIONS, state);
                }
                return true;
            }
            default -> {
                RegionFlag f = RegionFlag.of(key);
                if (f == null || state == null) {
                    return false;
                }
                RegionBuilder.flag(r, f, state);
                return true;
            }
        }
    }
}
