package dev.nexus.world.listener;

import dev.nexus.core.message.Placeholders;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.region.Region;
import dev.nexus.world.region.RegionFlag;
import dev.nexus.world.region.RegionManager;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Entry/exit flags, greeting/farewell messages, the fly flag and blocked commands. */
public final class MovementListener implements Listener {

    private final NexusWorld plugin;
    private final RegionManager regions;
    /** The regions each player was in after their last block move. */
    private final Map<UUID, Set<Region>> inside = new ConcurrentHashMap<>();
    /** Players whose flight NexusWorld turned on (and so turns off again). */
    private final Set<UUID> grantedFlight = ConcurrentHashMap.newKeySet();

    public MovementListener(NexusWorld plugin) {
        this.plugin = plugin;
        this.regions = plugin.regions();
    }

    private Set<Region> regionsAt(Location loc) {
        return new HashSet<>(regions.at(loc));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()
                && from.getWorld() == to.getWorld()) {
            return;
        }
        if (!handle(e.getPlayer(), from, to)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo() == null || !handle(e.getPlayer(), e.getFrom(), e.getTo())) {
            e.setCancelled(true);
        }
    }

    /** Applies entry/exit rules for a move; false when the move must be cancelled. */
    boolean handle(Player p, Location from, Location to) {
        Set<Region> before = inside.computeIfAbsent(p.getUniqueId(), u -> regionsAt(from));
        Set<Region> after = regionsAt(to);
        if (before.equals(after)) {
            applyFly(p, to);
            return true;
        }
        boolean entering = after.stream().anyMatch(r -> !before.contains(r));
        boolean leaving = before.stream().anyMatch(r -> !after.contains(r));
        if (entering && !regions.allows(to, RegionFlag.ENTRY, p)) {
            plugin.deny(p, RegionFlag.ENTRY);
            return false;
        }
        if (leaving && !regions.allows(from, RegionFlag.EXIT, p)) {
            plugin.deny(p, RegionFlag.EXIT);
            return false;
        }
        inside.put(p.getUniqueId(), after);
        for (Region r : before) {
            if (!after.contains(r) && r.farewell() != null) {
                notify(p, r.farewell(), r);
            }
        }
        for (Region r : after) {
            if (!before.contains(r) && r.greeting() != null) {
                notify(p, r.greeting(), r);
            }
        }
        applyFly(p, to);
        return true;
    }

    private void notify(Player p, String text, Region r) {
        String mode = plugin.settingsFile().getString("greetings.display", "actionbar").toLowerCase(Locale.ROOT);
        net.kyori.adventure.text.Component c = plugin.messages().format(text,
                Placeholders.of("region", r.id(), "player", p.getName()), p);
        switch (mode) {
            case "chat" -> p.sendMessage(c);
            case "title" -> p.showTitle(net.kyori.adventure.title.Title.title(net.kyori.adventure.text.Component.empty(), c));
            default -> p.sendActionBar(c);
        }
    }

    private void applyFly(Player p, Location at) {
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                || !plugin.settingsFile().getBoolean("fly.manage", true)) {
            return;
        }
        Optional<Boolean> fly = regions.query(at, RegionFlag.FLY, p);
        if (fly.isPresent() && fly.get()) {
            if (!p.getAllowFlight()) {
                p.setAllowFlight(true);
                grantedFlight.add(p.getUniqueId());
            }
            return;
        }
        boolean denied = fly.isPresent();
        if (grantedFlight.remove(p.getUniqueId()) || (denied && p.getAllowFlight())) {
            p.setFlying(false);
            p.setAllowFlight(false);
            p.setFallDistance(0);
        }
    }

    /** Takes back flight NexusWorld gave (on disable). */
    public void restoreFlight() {
        for (UUID uuid : List.copyOf(grantedFlight)) {
            Player p = plugin.getServer().getPlayer(uuid);
            if (p != null) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
        }
        grantedFlight.clear();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        inside.put(e.getPlayer().getUniqueId(), regionsAt(e.getPlayer().getLocation()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        inside.remove(uuid);
        if (grantedFlight.remove(uuid)) {
            e.getPlayer().setFlying(false);
            e.getPlayer().setAllowFlight(false);
        }
        plugin.forget(uuid);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        List<Region> here = regions.at(p.getLocation());
        if (here.isEmpty() || plugin.nexus().permissions().has(p, "nexusworld.bypass")
                || plugin.nexus().permissions().has(p, "nexusworld.bypass.commands")) {
            return;
        }
        String typed = normalize(e.getMessage());
        for (Region r : here) {
            if (r.isMember(p.getUniqueId()) && plugin.settingsFile().getBoolean("blocked-commands.members-exempt", false)) {
                continue;
            }
            for (String blocked : r.blockedCommandsInherited()) {
                if (typed.equals(blocked) || typed.startsWith(blocked + " ")) {
                    plugin.messages().send(p, "deny.command", Placeholders.of("command", blocked, "region", r.id()));
                    e.setCancelled(true);
                    return;
                }
            }
        }
    }

    /** "/Minecraft:Home a" -> "home a". */
    static String normalize(String message) {
        String m = message.trim().toLowerCase(Locale.ROOT);
        if (m.startsWith("/")) {
            m = m.substring(1);
        }
        int space = m.indexOf(' ');
        String label = space < 0 ? m : m.substring(0, space);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        return space < 0 ? label : label + m.substring(space);
    }
}
