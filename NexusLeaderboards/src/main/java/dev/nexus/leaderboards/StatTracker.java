package dev.nexus.leaderboards;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts kills, deaths and killstreaks. The database is the truth; online players' counters are cached so
 * placeholders cost nothing, and the cache is replaced by the row the database returned after each change.
 */
public final class StatTracker implements Listener {

    private final Plugin plugin;
    private final StatStore store;
    private final Map<UUID, Stats> cache = new ConcurrentHashMap<>();
    /** Last kill of "killer:victim" in milliseconds, to stop two friends farming each other. */
    private final Map<String, Long> lastKill = new ConcurrentHashMap<>();
    private volatile long sameVictimMillis = 120_000;

    public StatTracker(Plugin plugin, StatStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    public void configure(int sameVictimSeconds) {
        this.sameVictimMillis = Math.max(0, sameVictimSeconds) * 1000L;
    }

    /** The cached counters of an online player, or zeros. */
    public Stats stats(UUID id) {
        return cache.getOrDefault(id, Stats.ZERO);
    }

    public CompletableFuture<Stats> reload(UUID id, String name) {
        return store.load(id, name).thenApply(s -> remember(id, s));
    }

    private Stats remember(UUID id, Stats s) {
        // a player who left in the meantime is not cached again
        if (plugin.getServer().getPlayer(id) != null) {
            cache.put(id, s);
        }
        return s;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        reload(e.getPlayer().getUniqueId(), e.getPlayer().getName()).exceptionally(t -> {
            plugin.getLogger().warning("Could not load stats for " + e.getPlayer().getName() + ": " + t.getMessage());
            return null;
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        cache.remove(id);
        lastKill.keySet().removeIf(k -> k.startsWith(id.toString()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        record(e.getEntity(), e.getEntity().getKiller());
    }

    /** Counts one death for {@code victim} and, unless it was a suicide or a repeat kill, one kill for {@code killer} (may be null). */
    public void record(Player victim, Player killer) {
        store.death(victim.getUniqueId(), victim.getName()).thenAccept(s -> remember(victim.getUniqueId(), s)).exceptionally(this::failed);
        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        String key = killer.getUniqueId() + ":" + victim.getUniqueId();
        long now = System.currentTimeMillis();
        Long last = lastKill.get(key);
        if (last != null && now - last < sameVictimMillis) {
            return;
        }
        lastKill.put(key, now);
        store.kill(killer.getUniqueId(), killer.getName()).thenAccept(s -> remember(killer.getUniqueId(), s)).exceptionally(this::failed);
    }

    private Void failed(Throwable t) {
        plugin.getLogger().warning("Could not save a kill or death: " + t.getMessage());
        return null;
    }

    public void clear() {
        cache.clear();
        lastKill.clear();
    }
}
