package dev.nexus.holograms;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Owns every hologram and its entities. All methods are for the main thread. Database writes are queued and never
 * awaited; start-up reads are done once before the first tick of the plugin.
 */
public final class HologramService implements Listener {

    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    public static final int MAX_LINES = 30;
    public static final int MAX_LINE_LENGTH = 400;
    public static final int MAX_HOLOGRAMS = 1000;

    public enum Result { OK, EXISTS, UNKNOWN, BAD_NAME, BAD_LINE, TOO_MANY, BAD_VALUE, WORLD_MISSING }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final HologramStore store;
    private final NamespacedKey tag;
    private final Map<String, HologramView> views = new LinkedHashMap<>();
    private BukkitTask task;
    /** Seconds the refresh task runs at, in ticks. */
    private int resolution = 10;
    private int defaultInterval;
    /** Server ticks since start, advanced by the refresh task, so intervals follow the game clock and not the wall clock. */
    private long clock;

    public HologramService(Plugin plugin, NexusAPI nexus, HologramStore store) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.tag = new NamespacedKey(plugin, "hologram");
    }

    public void configure(int resolutionTicks, int defaultIntervalTicks) {
        this.resolution = Math.max(1, resolutionTicks);
        this.defaultInterval = Math.max(0, defaultIntervalTicks);
        if (task != null) {
            start();
        }
    }

    public int defaultInterval() {
        return defaultInterval;
    }

    public void loadFromStore() throws java.sql.SQLException {
        views.clear();
        for (Hologram h : store.loadAll().values()) {
            views.put(key(h.name()), new HologramView(plugin, nexus, tag, h));
        }
    }

    /** Starts the refresh task and spawns holograms in chunks that are already loaded. */
    public void start() {
        if (task != null) {
            task.cancel();
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, resolution, resolution);
        spawnLoaded();
    }

    /** Stops the task and removes every entity. Idempotent. */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        views.values().forEach(HologramView::despawn);
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    // queries

    public Hologram get(String name) {
        HologramView v = views.get(key(name));
        return v == null ? null : v.hologram();
    }

    public Collection<Hologram> all() {
        List<Hologram> out = new ArrayList<>(views.size());
        views.values().forEach(v -> out.add(v.hologram()));
        return out;
    }

    public List<Hologram> near(Location at, double radius) {
        List<Hologram> out = new ArrayList<>();
        for (Hologram h : all()) {
            Location l = h.location().toLocation();
            if (l.getWorld() != null && l.getWorld().equals(at.getWorld()) && l.distance(at) <= radius) {
                out.add(h);
            }
        }
        out.sort(java.util.Comparator.comparingDouble(h -> h.location().toLocation().distanceSquared(at)));
        return out;
    }

    public int spawnedEntities() {
        return views.values().stream().mapToInt(HologramView::entityCount).sum();
    }

    // changes

    public Result create(String name, Location at, String firstLine) {
        if (!NAME.matcher(name).matches()) {
            return Result.BAD_NAME;
        }
        if (views.containsKey(key(name))) {
            return Result.EXISTS;
        }
        if (views.size() >= MAX_HOLOGRAMS) {
            return Result.TOO_MANY;
        }
        Hologram h = new Hologram(name, StoredLocation.of(at));
        h.updateTicks(defaultInterval);
        h.lines().add(Line.text(firstLine == null || firstLine.isBlank() ? "<gradient:#7F5AF0:#4F8CFF>" + name + "</gradient>" : firstLine));
        HologramView v = new HologramView(plugin, nexus, tag, h);
        views.put(key(name), v);
        changed(v);
        return Result.OK;
    }

    /** Adds a finished hologram (used by the importer). The name must be free. */
    public Result add(Hologram h) {
        if (!NAME.matcher(h.name()).matches()) {
            return Result.BAD_NAME;
        }
        if (views.containsKey(key(h.name()))) {
            return Result.EXISTS;
        }
        if (views.size() >= MAX_HOLOGRAMS) {
            return Result.TOO_MANY;
        }
        HologramView v = new HologramView(plugin, nexus, tag, h);
        views.put(key(h.name()), v);
        changed(v);
        return Result.OK;
    }

    public Result delete(String name) {
        HologramView v = views.remove(key(name));
        if (v == null) {
            return Result.UNKNOWN;
        }
        v.despawn();
        store.delete(v.hologram().name());
        return Result.OK;
    }

    private Result edit(String name, java.util.function.Function<Hologram, Result> change) {
        HologramView v = views.get(key(name));
        if (v == null) {
            return Result.UNKNOWN;
        }
        Result r = change.apply(v.hologram());
        if (r == Result.OK) {
            changed(v);
        }
        return r;
    }

    private static boolean validLine(Line line) {
        return line != null && line.content() != null && line.content().length() <= MAX_LINE_LENGTH
                && (line.type() == Line.Type.TEXT || !line.content().isBlank());
    }

    public Result addLine(String name, Line line) {
        return edit(name, h -> {
            if (!validLine(line)) {
                return Result.BAD_LINE;
            }
            if (h.lines().size() >= MAX_LINES) {
                return Result.TOO_MANY;
            }
            h.lines().add(line);
            return Result.OK;
        });
    }

    /** {@code index} is zero based; inserting at the size appends. */
    public Result insertLine(String name, int index, Line line) {
        return edit(name, h -> {
            if (!validLine(line) || index < 0 || index > h.lines().size()) {
                return Result.BAD_LINE;
            }
            if (h.lines().size() >= MAX_LINES) {
                return Result.TOO_MANY;
            }
            h.lines().add(index, line);
            return Result.OK;
        });
    }

    public Result setLine(String name, int index, Line line) {
        return edit(name, h -> {
            if (!validLine(line) || index < 0 || index >= h.lines().size()) {
                return Result.BAD_LINE;
            }
            h.lines().set(index, line);
            return Result.OK;
        });
    }

    public Result removeLine(String name, int index) {
        return edit(name, h -> {
            if (index < 0 || index >= h.lines().size() || h.lines().size() == 1) {
                return Result.BAD_LINE;
            }
            h.lines().remove(index);
            return Result.OK;
        });
    }

    public Result swapLines(String name, int a, int b) {
        return edit(name, h -> {
            int n = h.lines().size();
            if (a < 0 || b < 0 || a >= n || b >= n) {
                return Result.BAD_LINE;
            }
            java.util.Collections.swap(h.lines(), a, b);
            return Result.OK;
        });
    }

    public Result move(String name, Location to) {
        return edit(name, h -> {
            h.location(StoredLocation.of(to));
            return Result.OK;
        });
    }

    public Result setPermission(String name, String permission) {
        return edit(name, h -> {
            if (permission != null && !permission.matches("[A-Za-z0-9_.*-]{0,100}")) {
                return Result.BAD_VALUE;
            }
            h.permission(permission);
            return Result.OK;
        });
    }

    public Result setInterval(String name, int ticks) {
        return edit(name, h -> {
            if (ticks < 0 || ticks > 72_000) {
                return Result.BAD_VALUE;
            }
            h.updateTicks(ticks);
            return Result.OK;
        });
    }

    public Result setPersonal(String name, boolean personal) {
        return edit(name, h -> {
            h.personal(personal);
            return Result.OK;
        });
    }

    public Result setEnabled(String name, boolean enabled) {
        return edit(name, h -> {
            h.enabled(enabled);
            return Result.OK;
        });
    }

    public Result setViewDistance(String name, double blocks) {
        return edit(name, h -> {
            if (blocks < 4 || blocks > 256) {
                return Result.BAD_VALUE;
            }
            h.viewDistance(blocks);
            return Result.OK;
        });
    }

    public Result setScale(String name, float scale) {
        return edit(name, h -> {
            if (scale < 0.2f || scale > 8f) {
                return Result.BAD_VALUE;
            }
            h.scale(scale);
            return Result.OK;
        });
    }

    public Result setBackground(String name, int argb) {
        return edit(name, h -> {
            h.background(argb);
            return Result.OK;
        });
    }

    public Result setShadow(String name, boolean shadow) {
        return edit(name, h -> {
            h.shadow(shadow);
            return Result.OK;
        });
    }

    public Result hideFor(String name, UUID player, boolean hidden) {
        return edit(name, h -> {
            if (hidden) {
                h.hiddenFor().add(player);
            } else {
                h.hiddenFor().remove(player);
            }
            return Result.OK;
        });
    }

    private void changed(HologramView v) {
        store.save(v.hologram()).exceptionally(e -> {
            plugin.getLogger().warning("Could not save hologram " + v.hologram().name() + ": " + e.getMessage());
            return null;
        });
        respawn(v);
    }

    // entities

    private void respawn(HologramView v) {
        v.despawn();
        Hologram h = v.hologram();
        if (!h.enabled() || h.lines().isEmpty()) {
            return;
        }
        World world = plugin.getServer().getWorld(h.location().world());
        if (world == null) {
            return;
        }
        Location l = h.location().toLocation();
        if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) {
            return;
        }
        if (h.personal()) {
            for (Player p : world.getPlayers()) {
                if (inRange(p, h)) {
                    v.spawnFor(world, p);
                }
            }
        } else {
            v.spawnShared(world);
            if (h.restricted()) {
                v.updateVisibility(world.getPlayers(), this::canSee);
            }
        }
    }

    private void spawnLoaded() {
        for (HologramView v : views.values()) {
            respawn(v);
        }
    }

    /** Removes display entities that carry this plugin's tag but belong to no live view (left by a crash or a reload). */
    public int purgeStray(Chunk chunk) {
        int removed = 0;
        for (Entity e : chunk.getEntities()) {
            if (e instanceof Display && e.getPersistentDataContainer().has(tag) && views.values().stream().noneMatch(v -> v.owns(e))) {
                e.remove();
                removed++;
            }
        }
        return removed;
    }

    private boolean inRange(Player p, Hologram h) {
        Location l = h.location().toLocation();
        return l.getWorld() != null && l.getWorld().equals(p.getWorld())
                && l.distanceSquared(p.getLocation()) <= h.viewDistance() * h.viewDistance();
    }

    boolean canSee(Player p, Hologram h) {
        if (!h.enabled() || h.hiddenFor().contains(p.getUniqueId()) || !inRange(p, h)) {
            return false;
        }
        return h.permission().isEmpty() || nexus.permissions().has(p, h.permission());
    }

    private void tick() {
        clock += resolution;
        Map<UUID, Player> online = new HashMap<>();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            online.put(p.getUniqueId(), p);
        }
        for (HologramView v : views.values()) {
            Hologram h = v.hologram();
            if (!h.enabled() || !v.spawned() && !h.personal()) {
                continue;
            }
            World world = plugin.getServer().getWorld(h.location().world());
            if (world == null) {
                continue;
            }
            if (h.personal()) {
                // spawn for players who came near, drop copies of those who left
                boolean loaded = world.isChunkLoaded(h.location().blockX() >> 4, h.location().blockZ() >> 4);
                for (Player p : world.getPlayers()) {
                    if (loaded && inRange(p, h)) {
                        v.spawnFor(world, p);
                    } else {
                        v.removeFor(p.getUniqueId());
                    }
                }
                for (UUID id : v.personalViewers()) {
                    Player p = online.get(id);
                    if (p == null || !p.getWorld().equals(world)) {
                        v.removeFor(id);
                    }
                }
            } else if (h.restricted()) {
                v.updateVisibility(world.getPlayers(), this::canSee);
            }
            if (h.updateTicks() > 0 && clock - v.lastUpdate >= h.updateTicks()) {
                v.refreshText(online, clock);
            }
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        Chunk chunk = e.getChunk();
        purgeStray(chunk);
        for (HologramView v : views.values()) {
            Hologram h = v.hologram();
            if (v.spawned() || !h.enabled() || !h.location().world().equals(chunk.getWorld().getName())) {
                continue;
            }
            Location l = h.location().toLocation();
            if (l.getBlockX() >> 4 == chunk.getX() && l.getBlockZ() >> 4 == chunk.getZ()) {
                respawn(v);
            }
        }
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent e) {
        Chunk chunk = e.getChunk();
        for (HologramView v : views.values()) {
            Location l = v.hologram().location().toLocation();
            if (v.hologram().location().world().equals(chunk.getWorld().getName())
                    && l.getBlockX() >> 4 == chunk.getX() && l.getBlockZ() >> 4 == chunk.getZ()) {
                v.despawn();
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        for (HologramView v : views.values()) {
            v.removeFor(e.getPlayer().getUniqueId());
            v.forgetViewer(e.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        for (HologramView v : views.values()) {
            v.removeFor(e.getPlayer().getUniqueId());
            v.forgetViewer(e.getPlayer().getUniqueId());
        }
    }
}
