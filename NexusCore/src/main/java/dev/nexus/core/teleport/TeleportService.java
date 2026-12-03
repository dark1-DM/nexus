package dev.nexus.core.teleport;

import dev.nexus.core.event.NexusTeleportEvent;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;

/**
 * Teleports with warm-up, movement/damage cancellation, safety checks and plugin vetoes.
 * Shared by NexusWarps, NexusHomes, NexusSpawn and any other Nexus plugin so behaviour stays consistent.
 * <p>
 * Must be called from the main server thread. Messages come from NexusCore's messages.yml
 * ({@code teleport.*}); sounds from config.yml ({@code teleport.sounds.*}).
 */
public final class TeleportService implements Listener {

    private final Plugin plugin;
    private final MessageBundle messages;
    private final dev.nexus.core.util.SoundService sounds;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final List<TeleportBlocker> blockers = new CopyOnWriteArrayList<>();
    private volatile TeleportRequest defaults = new TeleportRequest(3, true, true, true, "nexus.teleport.bypass-delay", "generic");
    private volatile String countdownSound = "";
    private volatile String successSound = "";
    private volatile String cancelSound = "";
    private volatile BiFunction<Player, Location, CompletableFuture<Boolean>> executor =
            (player, location) -> player.teleportAsync(location, PlayerTeleportEvent.TeleportCause.PLUGIN);

    private final class Pending {
        final Player player;
        final Location destination;
        final TeleportRequest request;
        final int startX;
        final int startY;
        final int startZ;
        final UUID startWorld;
        final CompletableFuture<TeleportResult> future = new CompletableFuture<>();
        BukkitTask task;
        int secondsLeft;

        Pending(Player player, Location destination, TeleportRequest request) {
            this.player = player;
            this.destination = destination;
            this.request = request;
            Location loc = player.getLocation();
            this.startX = loc.getBlockX();
            this.startY = loc.getBlockY();
            this.startZ = loc.getBlockZ();
            this.startWorld = loc.getWorld().getUID();
            this.secondsLeft = request.delaySeconds();
        }
    }

    public TeleportService(Plugin plugin, MessageBundle messages, dev.nexus.core.util.SoundService sounds) {
        this.sounds = sounds;
        this.plugin = plugin;
        this.messages = messages;
    }

    /** Applies config values; called on enable and reload. */
    public void configure(TeleportRequest defaults, String countdownSound, String successSound, String cancelSound) {
        this.defaults = defaults;
        this.countdownSound = countdownSound;
        this.successSound = successSound;
        this.cancelSound = cancelSound;
    }

    /** Server-wide defaults from NexusCore's config. Plugins usually start from these and override the delay. */
    public TeleportRequest defaults() {
        return defaults;
    }

    /**
     * Replaces how the final teleport is performed (default: Paper's {@code teleportAsync}).
     * Useful for tests or for plugins that wrap teleports, e.g. to add effects.
     */
    public void setExecutor(BiFunction<Player, Location, CompletableFuture<Boolean>> executor) {
        this.executor = executor;
    }

    public void registerBlocker(TeleportBlocker blocker) {
        blockers.add(blocker);
    }

    public void unregisterBlocker(TeleportBlocker blocker) {
        blockers.remove(blocker);
    }

    public boolean hasPending(Player player) {
        return pending.containsKey(player.getUniqueId());
    }

    /** Teleports using the server defaults with the given reason. */
    public CompletableFuture<TeleportResult> teleport(Player player, Location destination, String reason) {
        return teleport(player, destination, defaults.withReason(reason));
    }

    /**
     * Starts a teleport. The future completes on the main thread once the teleport finished or was cancelled.
     * A new request for the same player replaces (and completes with {@link TeleportResult#REPLACED}) the old one.
     */
    public CompletableFuture<TeleportResult> teleport(Player player, Location destination, TeleportRequest request) {
        if (destination == null || destination.getWorld() == null) {
            return CompletableFuture.completedFuture(TeleportResult.FAILED);
        }
        Location target = destination.clone();
        for (TeleportBlocker blocker : blockers) {
            String reason = blocker.check(player, target, request);
            if (reason != null) {
                if (!reason.isEmpty()) {
                    player.sendMessage(TextFormatter.parse(reason));
                }
                return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
            }
        }
        if (request.checkSafe() && !SafeLocation.isSafe(target)) {
            messages.send(player, "teleport.unsafe");
            return CompletableFuture.completedFuture(TeleportResult.UNSAFE);
        }
        Pending previous = pending.remove(player.getUniqueId());
        if (previous != null) {
            finish(previous, TeleportResult.REPLACED);
        }

        boolean bypass = request.bypassPermission() != null && player.hasPermission(request.bypassPermission());
        if (request.delaySeconds() <= 0 || bypass) {
            Pending immediate = new Pending(player, target, request);
            execute(immediate);
            return immediate.future;
        }

        Pending p = new Pending(player, target, request);
        pending.put(player.getUniqueId(), p);
        messages.send(player, "teleport.warmup", Placeholders.of("seconds", request.delaySeconds()));
        p.task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> tick(p), 20L, 20L);
        return p.future;
    }

    private void tick(Pending p) {
        if (pending.get(p.player.getUniqueId()) != p) {
            cancelTask(p);
            return;
        }
        if (!p.player.isOnline()) {
            pending.remove(p.player.getUniqueId(), p);
            finish(p, TeleportResult.PLAYER_OFFLINE);
            return;
        }
        p.secondsLeft--;
        if (p.secondsLeft <= 0) {
            pending.remove(p.player.getUniqueId(), p);
            cancelTask(p);
            execute(p);
            return;
        }
        messages.send(p.player, "teleport.countdown", Placeholders.of("seconds", p.secondsLeft));
        sounds.play(p.player, countdownSound);
    }

    private void execute(Pending p) {
        NexusTeleportEvent event = new NexusTeleportEvent(p.player, p.destination, p.request);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            finish(p, TeleportResult.BLOCKED);
            return;
        }
        Location target = event.getDestination();
        executor.apply(p.player, target).whenComplete((ok, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null || !Boolean.TRUE.equals(ok)) {
                        messages.send(p.player, "teleport.failed");
                        finish(p, TeleportResult.FAILED);
                    } else {
                        sounds.play(p.player, successSound);
                        finish(p, TeleportResult.SUCCESS);
                    }
                }));
    }

    /** Cancels a player's pending teleport, if any. */
    public boolean cancel(Player player) {
        Pending p = pending.remove(player.getUniqueId());
        if (p == null) {
            return false;
        }
        finish(p, TeleportResult.CANCELLED);
        return true;
    }

    /** Cancels every pending teleport (used on disable). */
    public void cancelAll() {
        for (Pending p : List.copyOf(pending.values())) {
            pending.remove(p.player.getUniqueId(), p);
            finish(p, TeleportResult.CANCELLED);
        }
    }

    private void finish(Pending p, TeleportResult result) {
        cancelTask(p);
        p.future.complete(result);
    }

    private void cancelTask(Pending p) {
        if (p.task != null) {
            p.task.cancel();
            p.task = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (pending.isEmpty()) {
            return;
        }
        Pending p = pending.get(event.getPlayer().getUniqueId());
        if (p == null || !p.request.cancelOnMove()) {
            return;
        }
        Location to = event.getTo();
        if (to.getBlockX() == p.startX && to.getBlockY() == p.startY && to.getBlockZ() == p.startZ
                && to.getWorld().getUID().equals(p.startWorld)) {
            return;
        }
        pending.remove(event.getPlayer().getUniqueId(), p);
        messages.send(p.player, "teleport.cancelled-move");
        sounds.play(p.player, cancelSound);
        finish(p, TeleportResult.CANCELLED_MOVE);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (pending.isEmpty() || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Pending p = pending.get(player.getUniqueId());
        if (p == null || !p.request.cancelOnDamage()) {
            return;
        }
        pending.remove(player.getUniqueId(), p);
        messages.send(player, "teleport.cancelled-damage");
        sounds.play(player, cancelSound);
        finish(p, TeleportResult.CANCELLED_DAMAGE);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Pending p = pending.remove(event.getPlayer().getUniqueId());
        if (p != null) {
            finish(p, TeleportResult.PLAYER_OFFLINE);
        }
    }
}
