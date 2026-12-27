package dev.nexus.essentials;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.social.BlockList;
import dev.nexus.core.teleport.TeleportRequest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Teleport requests. A request lives until it is answered, expires or one of the two players leaves. A player has one
 * open request of their own at a time: a new one replaces the old one. Main thread only.
 */
public final class TpaService implements Listener {

    private static final String NAMESPACE = "essentials";
    private static final String OFF_KEY = "tpa-off";
    private static final String COOLDOWN = "essentials:tpa";

    private record Request(boolean here, long expiresAt) {
    }

    private final NexusEssentials plugin;
    /** Target, then requester, newest last. */
    private final Map<UUID, LinkedHashMap<UUID, Request>> incoming = new HashMap<>();
    private final Set<UUID> off = new HashSet<>();
    private LongSupplier clock = System::currentTimeMillis;

    TpaService(NexusEssentials plugin) {
        this.plugin = plugin;
    }

    void start() {
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::purge, 600L, 600L);
    }

    void clock(LongSupplier source) {
        this.clock = source;
    }

    /** Sends a request. {@code here}: the target comes to the sender instead of the other way round. */
    public void request(Player from, Player to, boolean here) {
        if (from.equals(to)) {
            send(from, "tpa.self");
            return;
        }
        if (off.contains(to.getUniqueId()) || blocked(to.getUniqueId(), from.getUniqueId())) {
            send(from, "tpa.refused", "player", to.getName());
            return;
        }
        boolean bypass = from.hasPermission("nexusessentials.bypass.cooldown");
        long wait = plugin.nexus().cooldowns().remaining(from.getUniqueId(), COOLDOWN);
        if (!bypass && wait > 0) {
            plugin.nexus().coreMessages().send(from, "general.on-cooldown",
                    Placeholders.of("time", plugin.nexus().time().formatMillis(wait)));
            return;
        }
        int expire = Math.max(10, plugin.settingsFile().getInt("tpa.expire-seconds", 60));
        cancelFrom(from.getUniqueId());
        incoming.computeIfAbsent(to.getUniqueId(), k -> new LinkedHashMap<>())
                .put(from.getUniqueId(), new Request(here, clock.getAsLong() + expire * 1000L));
        plugin.nexus().cooldowns().set(from.getUniqueId(), COOLDOWN,
                plugin.settingsFile().getInt("tpa.cooldown-seconds", 10) * 1000L);
        plugin.messages().send(from, "tpa.sent", Placeholders.of("player", to.getName(), "seconds", expire));
        send(to, here ? "tpa.received-here" : "tpa.received", "player", from.getName());
    }

    /** Accepts the newest request, or the one from {@code name} when given. */
    public void accept(Player target, String name) {
        answer(target, name, true);
    }

    public void deny(Player target, String name) {
        answer(target, name, false);
    }

    private void answer(Player target, String name, boolean accept) {
        LinkedHashMap<UUID, Request> requests = incoming.get(target.getUniqueId());
        UUID from = null;
        Request request = null;
        if (requests != null) {
            long now = clock.getAsLong();
            requests.values().removeIf(r -> r.expiresAt() <= now);
            for (Map.Entry<UUID, Request> entry : requests.entrySet()) {
                Player sender = plugin.getServer().getPlayer(entry.getKey());
                if (name == null || sender != null && sender.getName().equalsIgnoreCase(name)) {
                    from = entry.getKey(); // keep going: the last one is the newest
                    request = entry.getValue();
                }
            }
        }
        if (request == null) {
            send(target, "tpa.none");
            return;
        }
        requests.remove(from);
        Player sender = plugin.getServer().getPlayer(from);
        if (sender == null) {
            send(target, "tpa.none");
            return;
        }
        if (!accept) {
            send(target, "tpa.you-denied", "player", sender.getName());
            send(sender, "tpa.denied", "player", target.getName());
            return;
        }
        send(target, "tpa.you-accepted", "player", sender.getName());
        send(sender, "tpa.accepted", "player", target.getName());
        Player traveller = request.here() ? target : sender;
        Player destination = request.here() ? sender : target;
        TeleportRequest teleport = plugin.nexus().teleports().defaults().withReason("tpa");
        plugin.nexus().teleports().teleport(traveller, destination.getLocation(), teleport);
    }

    /** Turns incoming requests off or on again; remembered across restarts. */
    public void toggle(Player player) {
        UUID uuid = player.getUniqueId();
        if (off.remove(uuid)) {
            plugin.nexus().players().removeData(uuid, NAMESPACE, OFF_KEY);
            send(player, "tpa.toggled-on");
        } else {
            off.add(uuid);
            incoming.remove(uuid);
            plugin.nexus().players().setData(uuid, NAMESPACE, OFF_KEY, "true");
            send(player, "tpa.toggled-off");
        }
    }

    void load(Player player) {
        UUID uuid = player.getUniqueId();
        plugin.nexus().players().getData(uuid, NAMESPACE, OFF_KEY).thenAccept(value -> {
            if (value.isPresent() && plugin.isEnabled()) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) {
                        off.add(uuid);
                    }
                });
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        incoming.remove(uuid);
        cancelFrom(uuid);
        off.remove(uuid);
    }

    private void cancelFrom(UUID requester) {
        incoming.values().forEach(map -> map.remove(requester));
        incoming.values().removeIf(Map::isEmpty);
    }

    private void purge() {
        long now = clock.getAsLong();
        incoming.values().forEach(map -> map.values().removeIf(r -> r.expiresAt() <= now));
        incoming.values().removeIf(Map::isEmpty);
    }

    /** Requester ids waiting for this player, oldest first (expired ones excluded). */
    public List<UUID> pending(UUID target) {
        purge();
        return new ArrayList<>(incoming.getOrDefault(target, new LinkedHashMap<>()).keySet());
    }

    private boolean blocked(UUID owner, UUID other) {
        BlockList list = plugin.getServer().getServicesManager().load(BlockList.class);
        return list != null && list.blocked(owner, other);
    }

    private void send(Player player, String key) {
        plugin.messages().send(player, key);
    }

    private void send(Player player, String key, String name, String value) {
        plugin.messages().send(player, key, Placeholders.of(name, value));
    }
}
