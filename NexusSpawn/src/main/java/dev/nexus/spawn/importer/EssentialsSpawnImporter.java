package dev.nexus.spawn.importer;

import dev.nexus.core.importer.EssentialsData;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.spawn.NexusSpawn;
import dev.nexus.spawn.SpawnService;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Copies spawns from EssentialsSpawn ({@code plugins/Essentials/spawn.yml}). The {@code default} spawn becomes
 * NexusSpawn's main spawn; every other group spawn becomes a spawn with the group's name, permission
 * {@code group.<name>} (granted by LuckPerms to group members) and priority 10. Essentials' newbie spawn
 * ({@code newbies.spawnpoint} in Essentials' config.yml) becomes the first-join spawn. Existing NexusSpawn spawns
 * are kept unless {@code overwrite} is given.
 */
public final class EssentialsSpawnImporter {

    private final NexusSpawn plugin;

    public EssentialsSpawnImporter(NexusSpawn plugin) {
        this.plugin = plugin;
    }

    /** What was read from Essentials: group name to location, and the newbie spawn group (or null). */
    public record Data(Map<String, StoredLocation> groups, String newbies, int invalid) {
    }

    public void start(CommandSender sender, boolean overwrite) {
        File folder = EssentialsData.folder(plugin);
        if (!new File(folder, "spawn.yml").isFile()) {
            plugin.messages().send(sender, "import.no-data", Placeholders.of("path", new File(folder, "spawn.yml").getPath()));
            return;
        }
        plugin.messages().send(sender, "import.started");
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            Data data = read(folder);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                int[] counts = apply(data, overwrite);
                plugin.messages().send(sender, "import.done", Placeholders.create().add("imported", counts[0])
                        .add("existing", counts[1]).add("invalid", counts[2] + data.invalid()));
                plugin.nexus().audit().record(sender, plugin, "spawn.import", "EssentialsX",
                        counts[0] + " imported, " + counts[1] + " existing" + (overwrite ? " (overwrite)" : ""));
            });
        });
    }

    /** Reads spawn.yml and the newbie setting. Off the main thread. */
    public static Data read(File essentials) {
        YamlConfiguration spawn = EssentialsData.file(essentials, "spawn.yml");
        Map<String, StoredLocation> groups = new LinkedHashMap<>();
        int invalid = 0;
        ConfigurationSection root = spawn.getConfigurationSection("spawns");
        if (root != null) {
            for (String group : root.getKeys(false)) {
                Optional<StoredLocation> loc = EssentialsData.location(root.getConfigurationSection(group));
                if (loc.isPresent()) {
                    groups.put(group.toLowerCase(Locale.ROOT), loc.get());
                } else {
                    invalid++;
                }
            }
        }
        String newbies = EssentialsData.file(essentials, "config.yml").getString("newbies.spawnpoint", "default");
        if (newbies == null || newbies.equalsIgnoreCase("none") || newbies.isBlank()) {
            newbies = null;
        }
        return new Data(groups, newbies == null ? null : newbies.toLowerCase(Locale.ROOT), invalid);
    }

    /** Creates the spawns (main thread). Returns {imported, existing, invalid}. */
    public int[] apply(Data data, boolean overwrite) {
        SpawnService spawns = plugin.spawns();
        int imported = 0;
        int existing = 0;
        int invalid = 0;
        for (Map.Entry<String, StoredLocation> e : data.groups().entrySet()) {
            boolean isDefault = e.getKey().equals("default");
            String name = isDefault ? spawns.mainName() : e.getKey();
            int r = create(name, e.getValue(), isDefault ? "" : "group." + e.getKey(), isDefault ? 0 : 10, overwrite);
            imported += r == 0 ? 1 : 0;
            existing += r == 1 ? 1 : 0;
            invalid += r == 2 ? 1 : 0;
        }
        if (data.newbies() != null && data.groups().containsKey(data.newbies())) {
            int r = create(spawns.firstJoinName(), data.groups().get(data.newbies()), "", 0, overwrite);
            imported += r == 0 ? 1 : 0;
            existing += r == 1 ? 1 : 0;
            invalid += r == 2 ? 1 : 0;
        }
        return new int[]{imported, existing, invalid};
    }

    /** 0 = created, 1 = exists (skipped), 2 = invalid name or world not loaded. */
    private int create(String name, StoredLocation loc, String permission, int priority, boolean overwrite) {
        if (plugin.spawns().get(name) != null && !overwrite) {
            return 1;
        }
        Location location = loc.toLocation();
        if (location == null) {
            return 2;
        }
        return plugin.spawns().set(name, location, permission, priority) ? 0 : 2;
    }
}
