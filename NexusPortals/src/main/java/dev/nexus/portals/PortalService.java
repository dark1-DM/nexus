package dev.nexus.portals;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Holds every portal, notices players walking into one and runs it. Main thread only. */
public final class PortalService {

    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    public static final int MAX_PORTALS = 500;
    public static final int MAX_COMMANDS = 10;
    public static final int MAX_COMMAND_LENGTH = 200;
    /** Portals bigger than this many blocks are refused; a mistaken selection should not turn a world into a portal. */
    public static final long MAX_VOLUME = 1_000_000L;

    public enum Result { OK, EXISTS, UNKNOWN, BAD_NAME, BAD_VALUE, TOO_MANY, TOO_BIG, NO_SELECTION }

    private final NexusPortals plugin;
    private final NexusAPI nexus;
    private final PortalStore store;
    private final Map<String, Portal> portals = new LinkedHashMap<>();
    /** Portals each online player currently stands in. A portal only fires when the player was outside it before. */
    private final Map<UUID, Set<String>> inside = new HashMap<>();
    private BukkitTask particleTask;
    private int particleInterval = 10;
    private double particleSpacing = 0.6;
    private int particleMax = 160;
    private double particleRange = 40;

    public PortalService(NexusPortals plugin, NexusAPI nexus, PortalStore store) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
    }

    public void configure(int intervalTicks, double spacing, int maxPoints, double range) {
        this.particleInterval = Math.max(2, intervalTicks);
        this.particleSpacing = Math.max(0.25, spacing);
        this.particleMax = Math.max(8, maxPoints);
        this.particleRange = Math.max(8, range);
        if (particleTask != null) {
            start();
        }
    }

    public void loadFromStore() throws java.sql.SQLException {
        portals.clear();
        portals.putAll(store.loadAll());
    }

    public void start() {
        stop();
        particleTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::drawParticles, particleInterval, particleInterval);
    }

    public void stop() {
        if (particleTask != null) {
            particleTask.cancel();
            particleTask = null;
        }
        inside.clear();
    }

    public Portal get(String name) {
        for (Portal p : portals.values()) {
            if (p.name().equalsIgnoreCase(name)) {
                return p;
            }
        }
        return null;
    }

    public Collection<Portal> all() {
        return new ArrayList<>(portals.values());
    }

    public List<Portal> at(Location l) {
        List<Portal> out = new ArrayList<>(1);
        for (Portal p : portals.values()) {
            if (p.contains(l)) {
                out.add(p);
            }
        }
        return out;
    }

    // changes

    public Result create(String name, String world, int[] box) {
        if (!NAME.matcher(name).matches()) {
            return Result.BAD_NAME;
        }
        if (get(name) != null) {
            return Result.EXISTS;
        }
        if (portals.size() >= MAX_PORTALS) {
            return Result.TOO_MANY;
        }
        Portal p = new Portal(name, world, box[0], box[1], box[2], box[3], box[4], box[5]);
        if (p.volume() > MAX_VOLUME) {
            return Result.TOO_BIG;
        }
        portals.put(name, p);
        save(p);
        return Result.OK;
    }

    public Result delete(String name) {
        Portal p = get(name);
        if (p == null) {
            return Result.UNKNOWN;
        }
        portals.remove(p.name());
        inside.values().forEach(set -> set.remove(p.name()));
        store.delete(p.name());
        return Result.OK;
    }

    public Result redefine(String name, String world, int[] box) {
        Portal p = get(name);
        if (p == null) {
            return Result.UNKNOWN;
        }
        Portal probe = new Portal(name, world, box[0], box[1], box[2], box[3], box[4], box[5]);
        if (probe.volume() > MAX_VOLUME) {
            return Result.TOO_BIG;
        }
        p.bounds(world, box[0], box[1], box[2], box[3], box[4], box[5]);
        save(p);
        return Result.OK;
    }

    private Result edit(String name, java.util.function.Function<Portal, Result> change) {
        Portal p = get(name);
        if (p == null) {
            return Result.UNKNOWN;
        }
        Result r = change.apply(p);
        if (r == Result.OK) {
            save(p);
        }
        return r;
    }

    public Result setDestination(String name, Destination d) {
        return edit(name, p -> {
            p.destination(d);
            return Result.OK;
        });
    }

    public Result setPermission(String name, String permission) {
        return edit(name, p -> {
            if (permission != null && !permission.matches("[A-Za-z0-9_.*-]{0,100}")) {
                return Result.BAD_VALUE;
            }
            p.permission(permission);
            return Result.OK;
        });
    }

    public Result setCooldown(String name, int seconds) {
        return edit(name, p -> {
            if (seconds < 0 || seconds > 86_400) {
                return Result.BAD_VALUE;
            }
            p.cooldownSeconds(seconds);
            return Result.OK;
        });
    }

    public Result setWarmup(String name, int seconds) {
        return edit(name, p -> {
            if (seconds < 0 || seconds > 30) {
                return Result.BAD_VALUE;
            }
            p.warmupSeconds(seconds);
            return Result.OK;
        });
    }

    public Result setSafeCheck(String name, boolean on) {
        return edit(name, p -> {
            p.safeCheck(on);
            return Result.OK;
        });
    }

    public Result setEnabled(String name, boolean on) {
        return edit(name, p -> {
            p.enabled(on);
            return Result.OK;
        });
    }

    public Result setParticle(String name, String particle) {
        return edit(name, p -> {
            if (!particle.isEmpty() && parseParticle(particle) == null) {
                return Result.BAD_VALUE;
            }
            p.particle(particle.toUpperCase(Locale.ROOT));
            return Result.OK;
        });
    }

    public Result setSound(String name, String sound) {
        return edit(name, p -> {
            if (sound.length() > 80) {
                return Result.BAD_VALUE;
            }
            p.sound(sound);
            return Result.OK;
        });
    }

    public Result setMessage(String name, String message) {
        return edit(name, p -> {
            if (message.length() > 300) {
                return Result.BAD_VALUE;
            }
            p.message(message);
            return Result.OK;
        });
    }

    public Result addCommand(String name, String line) {
        return edit(name, p -> {
            String l = line.trim();
            if (l.isEmpty() || l.length() > MAX_COMMAND_LENGTH) {
                return Result.BAD_VALUE;
            }
            if (p.commands().size() >= MAX_COMMANDS) {
                return Result.TOO_MANY;
            }
            p.commands().add(l.startsWith("[") ? l : "[console] " + l);
            return Result.OK;
        });
    }

    public Result removeCommand(String name, int index) {
        return edit(name, p -> {
            if (index < 0 || index >= p.commands().size()) {
                return Result.BAD_VALUE;
            }
            p.commands().remove(index);
            return Result.OK;
        });
    }

    public Result clearCommands(String name) {
        return edit(name, p -> {
            p.commands().clear();
            return Result.OK;
        });
    }

    private void save(Portal p) {
        store.save(p).exceptionally(e -> {
            plugin.getLogger().warning("Could not save portal " + p.name() + ": " + e.getMessage());
            return null;
        });
        edgeCache.remove(p.name());
    }

    // walking in

    /** Called when a player moved to a new block. */
    public void moved(Player player, Location to) {
        if (portals.isEmpty()) {
            return;
        }
        Set<String> was = inside.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
        Set<String> now = new HashSet<>();
        List<Portal> entered = new ArrayList<>(1);
        for (Portal p : portals.values()) {
            if (p.enabled() && p.contains(to)) {
                now.add(p.name());
                if (!was.contains(p.name())) {
                    entered.add(p);
                }
            }
        }
        was.clear();
        was.addAll(now);
        if (!entered.isEmpty()) {
            // one trigger per step; when boxes overlap the first created wins
            trigger(player, entered.getFirst());
        }
    }

    /** After a teleport the player counts as already inside whatever portal they landed in, so portals cannot bounce them back. */
    public void landed(Player player, Location to) {
        Set<String> now = new HashSet<>();
        for (Portal p : portals.values()) {
            if (p.contains(to)) {
                now.add(p.name());
            }
        }
        inside.put(player.getUniqueId(), now);
    }

    public void forget(UUID player) {
        inside.remove(player);
    }

    private static String cooldownKey(Portal p) {
        return "portal:" + p.name().toLowerCase(Locale.ROOT);
    }

    /** Runs a portal for a player: permission, cooldown, destination, then commands and effects. */
    public void trigger(Player player, Portal portal) {
        Placeholders ph = Placeholders.of("portal", portal.name());
        if (!portal.permission().isEmpty() && !nexus.permissions().has(player, portal.permission())) {
            message(player, "portal.no-permission", ph);
            return;
        }
        boolean bypass = nexus.permissions().has(player, "nexusportals.bypass.cooldown");
        long remaining = nexus.cooldowns().remaining(player.getUniqueId(), cooldownKey(portal));
        if (remaining > 0 && !bypass) {
            message(player, "portal.cooldown", ph.add("time", nexus.time().formatMillis(remaining)));
            return;
        }
        Destination d = portal.destination();
        if (d.type() == Destination.Type.NONE) {
            finish(player, portal, bypass);
            return;
        }
        Location target = resolve(player, d);
        if (target == null) {
            message(player, "portal.no-destination", ph);
            return;
        }
        boolean skipWarmup = nexus.permissions().has(player, "nexusportals.bypass.warmup");
        TeleportRequest defaults = nexus.teleports().defaults();
        TeleportRequest request = new TeleportRequest(skipWarmup ? 0 : portal.warmupSeconds(), true, true, portal.safeCheck(),
                defaults.bypassPermission(), "portal");
        nexus.teleports().teleport(player, target, request).thenAccept(result -> {
            if (result == TeleportResult.SUCCESS) {
                finish(player, portal, bypass);
            } else if (result == TeleportResult.FAILED) {
                message(player, "portal.unsafe", ph);
            }
        });
    }

    private void finish(Player player, Portal portal, boolean bypass) {
        if (!player.isOnline()) {
            return;
        }
        if (portal.cooldownSeconds() > 0 && !bypass) {
            nexus.cooldowns().set(player.getUniqueId(), cooldownKey(portal), portal.cooldownSeconds() * 1000L);
        }
        if (!portal.sound().isEmpty()) {
            nexus.sounds().play(player, portal.sound());
        }
        if (!portal.message().isEmpty()) {
            player.sendMessage(dev.nexus.core.message.TextFormatter.parse(
                    dev.nexus.core.placeholder.TextPlaceholders.apply(nexus, player, portal.message().replace("{player}", player.getName()))));
        }
        runCommands(player, portal);
    }

    private void runCommands(Player player, Portal portal) {
        for (String raw : portal.commands()) {
            String line = raw.trim();
            boolean asPlayer = line.regionMatches(true, 0, "[player]", 0, 8);
            String command = (line.startsWith("[") ? line.substring(line.indexOf(']') + 1) : line).trim()
                    .replace("%player%", player.getName()).replace("{player}", player.getName());
            if (command.startsWith("/")) {
                command = command.substring(1);
            }
            if (command.isEmpty()) {
                continue;
            }
            try {
                Bukkit.dispatchCommand(asPlayer ? player : Bukkit.getConsoleSender(), command);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Portal " + portal.name() + ": command '" + command + "' failed: " + e.getMessage());
            }
        }
    }

    private void message(Player player, String key, Placeholders ph) {
        // a player standing still in a portal is only told once per trigger; entering again tells again
        plugin.messages().send(player, key, ph);
    }

    /** The place a destination points at for this player, or null. */
    public Location resolve(Player player, Destination d) {
        return switch (d.type()) {
            case NONE -> null;
            case LOCATION -> d.location().isWorldLoaded() ? d.location().toLocation() : null;
            case SPAWN -> SpawnLink.spawn(plugin, d.target());
            case WORLD -> {
                World w = plugin.getServer().getWorld(d.target());
                if (w == null) {
                    yield null;
                }
                Location linked = SpawnLink.worldSpawn(plugin, w.getName(), player);
                yield linked != null ? linked : w.getSpawnLocation();
            }
        };
    }

    // particles

    private final Map<String, double[]> edgeCache = new HashMap<>();

    private double[] edges(Portal p) {
        return edgeCache.computeIfAbsent(p.name(), k -> {
            List<Double> pts = new ArrayList<>();
            double x1 = p.minX(), y1 = p.minY(), z1 = p.minZ(), x2 = p.maxX() + 1.0, y2 = p.maxY() + 1.0, z2 = p.maxZ() + 1.0;
            double[][] corners = {{x1, y1, z1}, {x2, y1, z1}, {x2, y1, z2}, {x1, y1, z2}, {x1, y2, z1}, {x2, y2, z1}, {x2, y2, z2}, {x1, y2, z2}};
            int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
            for (int[] e : edges) {
                double[] a = corners[e[0]], b = corners[e[1]];
                double length = Math.sqrt(Math.pow(b[0] - a[0], 2) + Math.pow(b[1] - a[1], 2) + Math.pow(b[2] - a[2], 2));
                int steps = Math.max(1, (int) Math.ceil(length / particleSpacing));
                for (int i = 0; i <= steps; i++) {
                    double t = (double) i / steps;
                    pts.add(a[0] + (b[0] - a[0]) * t);
                    pts.add(a[1] + (b[1] - a[1]) * t);
                    pts.add(a[2] + (b[2] - a[2]) * t);
                }
            }
            // very large boxes would flood the client, so only a spread subset of the points is kept
            int count = pts.size() / 3;
            if (count > particleMax) {
                double[] out = new double[particleMax * 3];
                for (int i = 0; i < particleMax; i++) {
                    int src = (int) ((long) i * count / particleMax) * 3;
                    out[i * 3] = pts.get(src);
                    out[i * 3 + 1] = pts.get(src + 1);
                    out[i * 3 + 2] = pts.get(src + 2);
                }
                return out;
            }
            double[] out = new double[pts.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = pts.get(i);
            }
            return out;
        });
    }

    /** Number of particles one outline draws; capped by {@code particles.max-points}. */
    public int outlinePoints(Portal p) {
        return edges(p).length / 3;
    }

    public static Particle parseParticle(String name) {
        try {
            return Particle.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void drawParticles() {
        if (portals.isEmpty()) {
            return;
        }
        for (Portal p : portals.values()) {
            if (!p.enabled() || p.particle().isEmpty()) {
                continue;
            }
            Particle particle = parseParticle(p.particle());
            World world = plugin.getServer().getWorld(p.world());
            if (particle == null || world == null) {
                continue;
            }
            double cx = (p.minX() + p.maxX() + 1) / 2.0, cy = (p.minY() + p.maxY() + 1) / 2.0, cz = (p.minZ() + p.maxZ() + 1) / 2.0;
            double reach = particleRange + Math.max(p.maxX() - p.minX(), Math.max(p.maxY() - p.minY(), p.maxZ() - p.minZ())) / 2.0;
            double[] pts = null;
            for (Player viewer : world.getPlayers()) {
                Location l = viewer.getLocation();
                double dx = l.getX() - cx, dy = l.getY() - cy, dz = l.getZ() - cz;
                if (dx * dx + dy * dy + dz * dz > reach * reach) {
                    continue;
                }
                if (pts == null) {
                    pts = edges(p);
                }
                for (int i = 0; i + 2 < pts.length; i += 3) {
                    viewer.spawnParticle(particle, pts[i], pts[i + 1], pts[i + 2], 1, 0, 0, 0, 0);
                }
            }
        }
    }

    public StoredLocation boxCenter(Portal p) {
        return new StoredLocation(p.world(), (p.minX() + p.maxX() + 1) / 2.0, p.minY(), (p.minZ() + p.maxZ() + 1) / 2.0, 0f, 0f);
    }
}
