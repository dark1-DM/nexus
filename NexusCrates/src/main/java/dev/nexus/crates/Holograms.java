package dev.nexus.crates;

import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Floating text above crate blocks. Built in: text displays that are never saved to the world (spawned when a crate's
 * chunk loads and gone with it, so nothing is left behind if the plugin is removed). With DecentHolograms installed
 * ({@code holograms.provider: auto} or {@code decentholograms}) the holograms are DecentHolograms holograms instead,
 * created without saving them to its files, so they show up in its tools and work with its features.
 */
public final class Holograms implements Listener {

    private final NexusCrates plugin;
    /** Spawned displays by crate block location key ("world,x,y,z"). */
    private final Map<String, TextDisplay> spawned = new HashMap<>();
    /** DecentHolograms hologram names by crate block key, when DecentHolograms is used. */
    private final Map<String, String> decent = new HashMap<>();
    private boolean warned;

    public Holograms(NexusCrates plugin) {
        this.plugin = plugin;
    }

    private static String key(Location l) {
        return l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    private boolean enabled() {
        return plugin.settingsFile().getBoolean("holograms.enabled", true);
    }

    /** True when the holograms are DecentHolograms holograms (provider auto or decentholograms, and it is running). */
    public boolean usesDecentHolograms() {
        String provider = plugin.settingsFile().getString("holograms.provider", "auto").toLowerCase(java.util.Locale.ROOT);
        return !provider.equals("builtin") && plugin.nexus().integrations().isActive("DecentHolograms")
                && plugin.getServer().getPluginManager().isPluginEnabled("DecentHolograms");
    }

    /** Removes all holograms and spawns them again for crate blocks in loaded chunks. */
    public void respawnAll() {
        removeAll();
        if (!enabled()) {
            return;
        }
        if (usesDecentHolograms()) {
            for (Crate crate : plugin.catalog().all()) {
                for (Location block : crate.blocks()) {
                    if (block.getWorld() != null) {
                        createDecent(crate, block);
                    }
                }
            }
            return;
        }
        for (Crate crate : plugin.catalog().all()) {
            for (Location block : crate.blocks()) {
                if (block.getWorld() != null && block.getWorld().isChunkLoaded(block.getBlockX() >> 4, block.getBlockZ() >> 4)) {
                    spawn(crate, block);
                }
            }
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!enabled() || !decent.isEmpty() || usesDecentHolograms()) {
            return;
        }
        Chunk chunk = event.getChunk();
        for (Crate crate : plugin.catalog().all()) {
            for (Location block : crate.blocks()) {
                if (block.getWorld() != null && block.getWorld().equals(chunk.getWorld())
                        && block.getBlockX() >> 4 == chunk.getX() && block.getBlockZ() >> 4 == chunk.getZ()) {
                    spawn(crate, block);
                }
            }
        }
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        spawned.entrySet().removeIf(e -> {
            Location l = e.getValue().getLocation();
            if (l.getWorld().equals(chunk.getWorld()) && l.getBlockX() >> 4 == chunk.getX() && l.getBlockZ() >> 4 == chunk.getZ()) {
                e.getValue().remove();
                return true;
            }
            return false;
        });
    }

    private void spawn(Crate crate, Location block) {
        String k = key(block);
        TextDisplay old = spawned.remove(k);
        if (old != null && old.isValid()) {
            old.remove();
        }
        if (crate.hologram().isEmpty()) {
            return;
        }
        List<Component> lines = new ArrayList<>();
        for (String line : crate.hologram()) {
            lines.add(TextFormatter.parse(line, plugin.crates().placeholders(crate).toResolvers()));
        }
        Component text = Component.join(JoinConfiguration.newlines(), lines);
        Location at = block.clone().add(0.5, plugin.settingsFile().getDouble("holograms.height", 1.3), 0.5);
        try {
            TextDisplay display = at.getWorld().spawn(at, TextDisplay.class, d -> {
                d.setPersistent(false);
                d.text(text);
                d.setBillboard(Display.Billboard.CENTER);
                d.setShadowed(true);
            });
            spawned.put(k, display);
        } catch (RuntimeException e) {
            if (!warned) {
                warned = true;
                plugin.getLogger().warning("Could not spawn crate holograms: " + e);
            }
        }
    }

    private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer LEGACY =
            net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
                    .character('&').hexCharacter('#').hexColors().build();

    /** DecentHolograms names allow letters, digits, - and _. */
    private static String decentName(String key) {
        return "nexuscrates_" + key.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private void createDecent(Crate crate, Location block) {
        String k = key(block);
        String name = decentName(k);
        if (crate.hologram().isEmpty()) {
            return;
        }
        List<String> lines = new ArrayList<>();
        for (String line : crate.hologram()) {
            // DecentHolograms reads &-colours and &#rrggbb, so MiniMessage is turned into that.
            lines.add(LEGACY.serialize(TextFormatter.parse(line, plugin.crates().placeholders(crate).toResolvers())));
        }
        Location at = block.clone().add(0.5, plugin.settingsFile().getDouble("holograms.height", 1.3)
                + plugin.settingsFile().getDouble("holograms.decentholograms-extra-height", 0.6), 0.5);
        try {
            Class<?> api = Class.forName("eu.decentsoftware.holograms.api.DHAPI");
            if (api.getMethod("getHologram", String.class).invoke(null, name) != null) {
                api.getMethod("removeHologram", String.class).invoke(null, name);
            }
            api.getMethod("createHologram", String.class, Location.class, boolean.class, List.class)
                    .invoke(null, name, at, false, lines);
            decent.put(k, name);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            if (!warned) {
                warned = true;
                plugin.getLogger().warning("Could not create DecentHolograms holograms (" + e
                        + "); set holograms.provider: builtin to use the built-in ones.");
            }
        }
    }

    public void removeAll() {
        if (!decent.isEmpty()) {
            try {
                java.lang.reflect.Method remove = Class.forName("eu.decentsoftware.holograms.api.DHAPI")
                        .getMethod("removeHologram", String.class);
                for (String name : decent.values()) {
                    remove.invoke(null, name);
                }
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                // DecentHolograms is gone (its holograms were never saved, so nothing is left behind)
            }
            decent.clear();
        }
        for (TextDisplay d : spawned.values()) {
            if (d.isValid()) {
                d.remove();
            }
        }
        spawned.clear();
    }

    public int count() {
        return spawned.size() + decent.size();
    }
}
