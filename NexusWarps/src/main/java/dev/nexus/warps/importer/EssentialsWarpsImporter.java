package dev.nexus.warps.importer;

import dev.nexus.core.importer.EssentialsData;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.warps.NexusWarps;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Copies warps from {@code plugins/Essentials/warps/*.yml} into NexusWarps as server warps. Files are read off
 * the main thread. When Essentials has {@code per-warp-permission: true}, each warp keeps its
 * {@code essentials.warps.<name>} permission so players keep exactly the access they had. Warps whose name exists
 * in NexusWarps are skipped unless {@code overwrite} is given (then only the location changes).
 */
public final class EssentialsWarpsImporter {

    /** One warp read from Essentials. */
    public record Entry(String name, StoredLocation location, String permission) {
    }

    private final NexusWarps plugin;
    private final AtomicBoolean running = new AtomicBoolean();

    public EssentialsWarpsImporter(NexusWarps plugin) {
        this.plugin = plugin;
    }

    public void start(CommandSender sender, boolean overwrite) {
        File folder = EssentialsData.folder(plugin);
        File warps = new File(folder, "warps");
        if (!warps.isDirectory()) {
            plugin.messages().send(sender, "import.no-data", Placeholders.of("path", warps.getPath()));
            return;
        }
        if (!running.compareAndSet(false, true)) {
            plugin.messages().send(sender, "import.busy");
            return;
        }
        plugin.messages().send(sender, "import.started");
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            List<Entry> entries;
            int unreadable;
            try {
                int[] bad = new int[1];
                entries = read(folder, bad);
                unreadable = bad[0];
            } catch (RuntimeException e) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    running.set(false);
                    plugin.getLogger().log(java.util.logging.Level.SEVERE, "Essentials warp import failed", e);
                    plugin.messages().send(sender, "import.failed", Placeholders.of("reason", String.valueOf(e.getMessage())));
                });
                return;
            }
            final int bad = unreadable;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                try {
                    int[] counts = plugin.warps().importWarps(entries, overwrite);
                    plugin.messages().send(sender, "import.done", Placeholders.create().add("imported", counts[0])
                            .add("existing", counts[1]).add("invalid", counts[2] + bad));
                    plugin.nexus().audit().record(sender, plugin, "warps.import", "EssentialsX",
                            counts[0] + " imported, " + counts[1] + " existing, " + (counts[2] + bad) + " invalid"
                                    + (overwrite ? " (overwrite)" : ""));
                } finally {
                    running.set(false);
                }
            });
        });
    }

    /** Reads every warp file. {@code bad[0]} counts files without a usable location. Off the main thread. */
    public static List<Entry> read(File essentials, int[] bad) {
        boolean perWarpPermission = EssentialsData.file(essentials, "config.yml").getBoolean("per-warp-permission", false);
        List<Entry> out = new ArrayList<>();
        File[] files = new File(essentials, "warps").listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) {
            return out;
        }
        for (File f : files) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(f);
            String fileName = f.getName().substring(0, f.getName().length() - 4);
            String name = yml.getString("name", fileName);
            Optional<StoredLocation> loc = EssentialsData.location(yml);
            if (loc.isEmpty()) {
                bad[0]++;
                continue;
            }
            out.add(new Entry(name, loc.get(), perWarpPermission ? "essentials.warps." + name.toLowerCase(java.util.Locale.ROOT) : null));
        }
        return out;
    }
}
