package dev.nexus.core.importer;

import dev.nexus.core.util.StoredLocation;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads EssentialsX data files for the Nexus importers (homes, warps, spawns, kits, balances). Only reads files;
 * nothing in the Essentials folder is changed, and Essentials does not need to be installed or running.
 * The file-reading methods do disk I/O: call them off the main thread.
 */
public final class EssentialsData {

    /** One {@code userdata/<uuid>.yml} file. */
    public record UserFile(UUID uuid, String name, YamlConfiguration data) {
    }

    private EssentialsData() {
    }

    /** {@code plugins/Essentials}, found next to the given plugin's data folder. */
    public static File folder(Plugin plugin) {
        return new File(plugin.getDataFolder().getParentFile(), "Essentials");
    }

    /**
     * Reads every {@code userdata/<uuid>.yml}. Files whose name isn't a UUID and NPC accounts are skipped.
     * Off the main thread.
     */
    public static List<UserFile> users(File essentials) {
        List<UserFile> out = new ArrayList<>();
        File[] files = new File(essentials, "userdata").listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) {
            return out;
        }
        for (File f : files) {
            UUID uuid;
            try {
                uuid = UUID.fromString(f.getName().substring(0, f.getName().length() - 4));
            } catch (IllegalArgumentException e) {
                continue;
            }
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(f);
            if (yml.getBoolean("npc", false)) {
                continue;
            }
            String name = yml.getString("last-account-name", yml.getString("lastAccountName", null));
            out.add(new UserFile(uuid, name, yml));
        }
        return out;
    }

    /** Loads a YAML file from the Essentials folder (empty when missing). Off the main thread. */
    public static YamlConfiguration file(File essentials, String path) {
        File f = new File(essentials, path);
        return f.isFile() ? YamlConfiguration.loadConfiguration(f) : new YamlConfiguration();
    }

    /**
     * Reads an Essentials location section: {@code world} (a world UUID in new versions, a name in old ones),
     * {@code world-name}, {@code x y z yaw pitch}. A world UUID is turned into the loaded world's name.
     */
    public static Optional<StoredLocation> location(ConfigurationSection s) {
        if (s == null || !s.contains("x") || !s.contains("z")) {
            return Optional.empty();
        }
        String world = worldName(s.getString("world-name", null), s.getString("world", null));
        if (world == null) {
            return Optional.empty();
        }
        return Optional.of(new StoredLocation(world, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"), (float) s.getDouble("pitch")));
    }

    static String worldName(String worldName, String world) {
        if (worldName != null && !worldName.isBlank()) {
            return worldName;
        }
        if (world == null || world.isBlank()) {
            return null;
        }
        try {
            UUID id = UUID.fromString(world);
            World loaded = Bukkit.getServer() == null ? null : Bukkit.getWorld(id);
            return loaded != null ? loaded.getName() : null;
        } catch (IllegalArgumentException notUuid) {
            return world;
        }
    }
}
