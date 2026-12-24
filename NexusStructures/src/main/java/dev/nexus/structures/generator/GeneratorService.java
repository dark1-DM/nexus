package dev.nexus.structures.generator;

import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.PlaceOptions;
import dev.nexus.structures.PlaceResult;
import dev.nexus.structures.Template;
import dev.nexus.structures.TemplateLibrary;
import dev.nexus.structures.TemplateMeta;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Turns a generator request into a saved template and, if asked, a placed structure. The blocks are computed and written to disk
 * off the main thread; the placement then goes through the normal sliced, journalled engine, so it can be undone with
 * {@code /structure undo}. Every generated design is saved as a template whose id comes from its settings
 * ({@code gen_house_1a2b3c4d}), so asking for the same design twice reuses the file.
 */
public final class GeneratorService {

    public static final String PERMISSION = "nexusstructures.generate";

    /** A generated template, and whether it was written now or already existed. */
    public record Built(TemplateLibrary.Loaded loaded, boolean reused) {
    }

    private final NexusStructures plugin;
    private final GeneratorRegistry registry = new GeneratorRegistry();
    private final Map<UUID, Long> lastRequest = new ConcurrentHashMap<>();
    private final AtomicLong generated = new AtomicLong();

    public GeneratorService(NexusStructures plugin) {
        this.plugin = plugin;
    }

    public GeneratorRegistry registry() {
        return registry;
    }

    public boolean enabled() {
        return plugin.settingsFile().getBoolean("generators.enabled", true);
    }

    /** Designs built since the server started. */
    public long generated() {
        return generated.get();
    }

    /** Largest design in blocks: the template limit for admins, and the (lower) generator limit for everyone else. */
    public long volumeLimit(boolean admin) {
        long global = plugin.service().settings().maxVolume();
        return admin ? global : Math.min(global, Math.max(1000, plugin.settingsFile().getLong("generators.max-volume", 40000)));
    }

    /** Seconds the player still has to wait, 0 when they may build. Admins never wait. */
    public int cooldownLeft(Player player) {
        if (player.hasPermission("nexusstructures.admin")) {
            return 0;
        }
        int cooldown = Math.max(0, plugin.settingsFile().getInt("generators.cooldown-seconds", 20));
        Long last = lastRequest.get(player.getUniqueId());
        if (last == null || cooldown == 0) {
            return 0;
        }
        long left = last + cooldown * 1000L - System.currentTimeMillis();
        return left <= 0 ? 0 : (int) Math.ceil(left / 1000.0);
    }

    /**
     * Checks a request and starts building it. Bad settings are reported at once as a {@link GeneratorException}; the returned
     * future completes on the main thread with the saved template. {@code customId} may be null.
     */
    public CompletableFuture<Built> prepare(Player player, String type, Map<String, String> settings, String customId) throws GeneratorException {
        boolean admin = player == null || player.hasPermission("nexusstructures.admin");
        if (!enabled()) {
            throw new GeneratorException("disabled", "");
        }
        if (player != null) {
            int wait = cooldownLeft(player);
            if (wait > 0) {
                throw new GeneratorException("cooldown", String.valueOf(wait));
            }
        }
        GeneratorRegistry.Design design = registry.design(type, settings, volumeLimit(admin));
        String id = design.templateId();
        if (customId != null && !customId.isEmpty()) {
            if (!TemplateLibrary.ID.matcher(customId).matches()) {
                throw new GeneratorException("bad-id", customId);
            }
            if (plugin.service().templates().get(customId) != null) {
                throw new GeneratorException("exists", customId);
            }
            id = customId;
        }
        TemplateLibrary.Loaded existing = plugin.service().templates().get(id);
        // The wait starts now so a second request cannot start while this one builds; a failed build gives it back.
        UUID waiting = player == null ? null : player.getUniqueId();
        long stamp = System.currentTimeMillis();
        Long beforeRequest = waiting == null ? null : lastRequest.put(waiting, stamp);
        if (existing != null) {
            return CompletableFuture.completedFuture(new Built(existing, true));
        }
        CompletableFuture<Built> result = new CompletableFuture<>();
        String saveId = id;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Template template = registry.build(design);
                TemplateMeta meta = metaOf(design);
                TemplateLibrary.Loaded loaded = plugin.service().templates().save(saveId, template, meta);
                generated.incrementAndGet();
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    plugin.service().store().saveTemplate(rowOf(loaded));
                    result.complete(new Built(loaded, false));
                });
            } catch (IOException | RuntimeException e) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (waiting != null) {
                        giveBackWait(waiting, stamp, beforeRequest);
                    }
                    result.completeExceptionally(e);
                });
            }
        });
        return result;
    }

    /** Undoes the wait of a request whose build failed, unless the player has made a newer request since. */
    private void giveBackWait(UUID player, long stamp, Long previous) {
        lastRequest.computeIfPresent(player, (id, now) -> now != stamp ? now : previous);
    }

    /** Places a built design centred on the location. */
    public CompletableFuture<PlaceResult> place(Player player, Built built, Location at, int rotation, int mirror, boolean force) {
        boolean allowed = force && player.hasPermission("nexusstructures.admin");
        return plugin.service().place(built.loaded().id(), at, new PlaceOptions(rotation, mirror, true, allowed, "generator", player.getUniqueId(), true));
    }

    private static dev.nexus.structures.StructureStore.TemplateRow rowOf(TemplateLibrary.Loaded l) {
        return new dev.nexus.structures.StructureStore.TemplateRow(l.id(), l.meta().name(), l.template().sizeX(), l.template().sizeY(),
                l.template().sizeZ(), l.template().solidCount(), l.hash(), "", l.file().lastModified());
    }

    private static TemplateMeta metaOf(GeneratorRegistry.Design d) {
        TemplateMeta base = TemplateMeta.defaults(d.templateId());
        return new TemplateMeta(d.title(), d.generator().description() + " Settings: " + d.params().canonical() + ".", "generated",
                d.generator().icon(), false, d.generator().groundOffset(), base.natural(), Map.of(), "", "", 0,
                List.of(), List.of(), List.of(), List.of());
    }
}
