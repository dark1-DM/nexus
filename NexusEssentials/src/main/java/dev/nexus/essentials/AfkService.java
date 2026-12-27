package dev.nexus.essentials;

import dev.nexus.core.message.Placeholders;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Marks players as away after a quiet period, and back when they move, look around, chat or use a command. */
public final class AfkService implements Listener {

    private final NexusEssentials plugin;
    private final Map<UUID, Long> lastActive = new ConcurrentHashMap<>();
    private final Set<UUID> away = ConcurrentHashMap.newKeySet();
    private LongSupplier clock = System::currentTimeMillis;

    AfkService(NexusEssentials plugin) {
        this.plugin = plugin;
    }

    void start() {
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::check, 200L, 200L);
    }

    void clock(LongSupplier source) {
        this.clock = source;
    }

    void check() {
        long after = plugin.settingsFile().getInt("afk.auto-after-seconds", 300) * 1000L;
        if (after <= 0) {
            return;
        }
        long now = clock.getAsLong();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Long last = lastActive.putIfAbsent(player.getUniqueId(), now);
            if (last != null && now - last >= after && away.add(player.getUniqueId())) {
                announce(player, true);
            }
        }
    }

    /** /afk: switches between away and back. */
    public void toggle(Player player) {
        if (away.contains(player.getUniqueId())) {
            active(player);
        } else {
            away.add(player.getUniqueId());
            announce(player, true);
        }
    }

    public boolean isAway(UUID player) {
        return away.contains(player);
    }

    /** Records activity; main thread only. */
    void active(Player player) {
        lastActive.put(player.getUniqueId(), clock.getAsLong());
        if (away.remove(player.getUniqueId())) {
            announce(player, false);
        }
    }

    private void announce(Player player, boolean gone) {
        plugin.messages().send(player, gone ? "afk.self-on" : "afk.self-off");
        if (!plugin.settingsFile().getBoolean("afk.announce", true)) {
            return;
        }
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (!other.equals(player) && other.canSee(player)) {
                plugin.messages().send(other, gone ? "afk.on" : "afk.off", Placeholders.of("player", player.getName()));
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), clock.getAsLong());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastActive.remove(event.getPlayer().getUniqueId());
        away.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        // Turning the head counts; being pushed by water or a cart without looking around does not.
        if (event.getFrom().getYaw() != event.getTo().getYaw() || event.getFrom().getPitch() != event.getTo().getPitch()) {
            active(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!event.getMessage().toLowerCase(java.util.Locale.ROOT).startsWith("/afk")) {
            active(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (event.isAsynchronous()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> active(player));
        } else {
            active(player);
        }
    }
}
