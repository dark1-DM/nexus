package dev.nexus.homes.importer;

import dev.nexus.core.importer.EssentialsData;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.homes.Home;
import dev.nexus.homes.HomeRepository;
import dev.nexus.homes.NexusHomes;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Copies homes from {@code plugins/Essentials/userdata/<uuid>.yml} ({@code homes:}) into NexusHomes. Reading and
 * writing happen off the main thread. A home whose name the player already uses in NexusHomes is skipped unless
 * {@code overwrite} is given; names that don't fit {@code homes.name-pattern} are skipped and counted. Home limits
 * are not applied to imported homes, so nobody loses a home they had.
 */
public final class EssentialsHomesImporter {

    /** Counts of one import run. */
    public record Result(int players, int imported, int existing, int invalid) {
    }

    private final NexusHomes plugin;
    private final HomeRepository repository;
    private final AtomicBoolean running = new AtomicBoolean();

    public EssentialsHomesImporter(NexusHomes plugin, HomeRepository repository) {
        this.plugin = plugin;
        this.repository = repository;
    }

    public void start(CommandSender sender, boolean overwrite) {
        File folder = EssentialsData.folder(plugin);
        if (!new File(folder, "userdata").isDirectory()) {
            plugin.messages().send(sender, "import.no-data", Placeholders.of("path", new File(folder, "userdata").getPath()));
            return;
        }
        if (!running.compareAndSet(false, true)) {
            plugin.messages().send(sender, "import.busy");
            return;
        }
        plugin.messages().send(sender, "import.started");
        run(folder, overwrite).whenComplete((result, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            running.set(false);
            if (error != null) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Essentials home import failed", error);
                plugin.messages().send(sender, "import.failed", Placeholders.of("reason", String.valueOf(error.getMessage())));
                return;
            }
            plugin.messages().send(sender, "import.done", Placeholders.create().add("players", result.players())
                    .add("imported", result.imported()).add("existing", result.existing()).add("invalid", result.invalid()));
            plugin.nexus().audit().record(sender, plugin, "homes.import", "EssentialsX",
                    result.imported() + " imported, " + result.existing() + " existing, " + result.invalid() + " invalid"
                            + (overwrite ? " (overwrite)" : ""));
        }));
    }

    /** Reads and writes everything off the main thread; the result completes on an async thread. */
    public CompletableFuture<Result> run(File folder, boolean overwrite) {
        CompletableFuture<Result> future = new CompletableFuture<>();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                future.complete(importAll(folder, overwrite));
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    private Result importAll(File folder, boolean overwrite) {
        int players = 0;
        int imported = 0;
        int existing = 0;
        int invalid = 0;
        Set<UUID> changed = new HashSet<>();
        for (EssentialsData.UserFile user : EssentialsData.users(folder)) {
            ConfigurationSection homes = user.data().getConfigurationSection("homes");
            if (homes == null || homes.getKeys(false).isEmpty()) {
                continue;
            }
            players++;
            Set<String> taken = new HashSet<>();
            List<Home> current = repository.load(user.uuid()).join();
            current.forEach(h -> taken.add(h.key()));
            for (String name : homes.getKeys(false)) {
                Optional<StoredLocation> loc = EssentialsData.location(homes.getConfigurationSection(name));
                if (loc.isEmpty() || !plugin.homes().settings().isValidName(name)) {
                    invalid++;
                    continue;
                }
                if (taken.contains(Home.key(name)) && !overwrite) {
                    existing++;
                    continue;
                }
                Home home = new Home(user.uuid(), name, loc.get(), plugin.homes().settings().defaultIcon(),
                        System.currentTimeMillis());
                repository.save(home).join();
                taken.add(home.key());
                imported++;
                changed.add(user.uuid());
            }
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> changed.forEach(plugin.homes()::invalidate));
        return new Result(players, imported, existing, invalid);
    }
}
