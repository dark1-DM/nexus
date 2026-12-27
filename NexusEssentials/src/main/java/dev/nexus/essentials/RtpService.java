package dev.nexus.essentials;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.SafeLocation;
import dev.nexus.core.teleport.TeleportResult;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;

/** /rtp: looks for a random safe, unprotected spot, loading one chunk at a time off the main thread. */
public final class RtpService {

    private static final String COOLDOWN = "essentials:rtp";

    private final NexusEssentials plugin;
    private final Random random = new Random();
    private final Set<UUID> searching = new HashSet<>();
    private final List<Predicate<Location>> exclusions = new ArrayList<>();
    private Function<Location, CompletableFuture<?>> loader = l -> l.getWorld().getChunkAtAsync(l);

    RtpService(NexusEssentials plugin) {
        this.plugin = plugin;
    }

    /** Spots matching {@code excluded} are never chosen (claims, for example). */
    public void addExclusion(Predicate<Location> excluded) {
        exclusions.add(excluded);
    }

    /** Replaces the chunk loading, for tests. */
    void loader(Function<Location, CompletableFuture<?>> replacement) {
        this.loader = replacement;
    }

    public void start(Player player) {
        UUID uuid = player.getUniqueId();
        if (searching.contains(uuid)) {
            plugin.messages().send(player, "rtp.busy");
            return;
        }
        long wait = plugin.nexus().cooldowns().remaining(uuid, COOLDOWN);
        if (wait > 0 && !player.hasPermission("nexusessentials.bypass.cooldown")) {
            plugin.nexus().coreMessages().send(player, "general.on-cooldown",
                    Placeholders.of("time", plugin.nexus().time().formatMillis(wait)));
            return;
        }
        World world = world(player.getWorld());
        if (world == null) {
            plugin.messages().send(player, "rtp.no-world");
            return;
        }
        searching.add(uuid);
        plugin.messages().send(player, "rtp.searching");
        attempt(player, world, Math.max(1, plugin.settingsFile().getInt("rtp.attempts", 12)));
    }

    /** The player's world if allowed, else the first allowed one, else null. */
    World world(World current) {
        if (allowed(current)) {
            return current;
        }
        return plugin.getServer().getWorlds().stream().filter(this::allowed).findFirst().orElse(null);
    }

    private boolean allowed(World world) {
        for (String prefix : plugin.settingsFile().getStringList("rtp.excluded-world-prefixes")) {
            if (!prefix.isEmpty() && world.getName().startsWith(prefix)) {
                return false;
            }
        }
        List<String> names = plugin.settingsFile().getStringList("rtp.worlds");
        return names.isEmpty() ? world.getEnvironment() == World.Environment.NORMAL : names.contains(world.getName());
    }

    private void attempt(Player player, World world, int left) {
        if (left <= 0 || !player.isOnline()) {
            searching.remove(player.getUniqueId());
            if (player.isOnline()) {
                plugin.messages().send(player, "rtp.failed");
            }
            return;
        }
        Location spot = randomSpot(world);
        loader.apply(spot).whenComplete((chunk, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            Location safe = error == null && player.isOnline() ? surface(player, spot) : null;
            if (safe == null) {
                attempt(player, world, left - 1);
                return;
            }
            searching.remove(player.getUniqueId());
            teleport(player, safe);
        }));
    }

    private void teleport(Player player, Location destination) {
        plugin.nexus().teleports().teleport(player, destination, "rtp").thenAccept(result -> {
            if (result == TeleportResult.SUCCESS) {
                plugin.nexus().cooldowns().setPersistent(player.getUniqueId(), COOLDOWN,
                        plugin.settingsFile().getInt("rtp.cooldown-seconds", 300) * 1000L);
                plugin.messages().send(player, "rtp.done");
            }
        });
    }

    /** A random column between the minimum and maximum radius around the world's spawn, inside the border. */
    Location randomSpot(World world) {
        double min = Math.max(0, plugin.settingsFile().getInt("rtp.min-radius", 300));
        double max = Math.max(min, plugin.settingsFile().getInt("rtp.max-radius", 3000));
        WorldBorder border = world.getWorldBorder();
        double half = border.getSize() / 2 - 2;
        Location centre = world.getSpawnLocation();
        double angle = random.nextDouble() * Math.PI * 2;
        double distance = min + random.nextDouble() * (max - min);
        double x = clamp(centre.getX() + Math.cos(angle) * distance, border.getCenter().getX(), half);
        double z = clamp(centre.getZ() + Math.sin(angle) * distance, border.getCenter().getZ(), half);
        return new Location(world, Math.floor(x) + 0.5, centre.getY(), Math.floor(z) + 0.5);
    }

    private static double clamp(double value, double centre, double half) {
        return Math.max(centre - half, Math.min(centre + half, value));
    }

    /** Where the player would stand in that column, or null if it is water, leaves, a hazard or protected. */
    Location surface(Player player, Location column) {
        World world = column.getWorld();
        Block ground = world.getHighestBlockAt(column.getBlockX(), column.getBlockZ());
        if (!ground.getType().isSolid() || Tag.LEAVES.isTagged(ground.getType())) {
            return null;
        }
        Location feet = new Location(world, column.getX(), ground.getY() + 1, column.getZ(),
                player.getLocation().getYaw(), 0);
        if (!SafeLocation.isSafe(feet) || plugin.nexus().regions().denies(feet, "build", player)
                || exclusions.stream().anyMatch(excluded -> excluded.test(feet))) {
            return null;
        }
        return feet;
    }
}
