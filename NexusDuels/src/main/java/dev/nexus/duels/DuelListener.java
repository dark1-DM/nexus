package dev.nexus.duels;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.UUID;

/** Keeps a match fair and closed: no damage from outside, no leaving by command, a lethal hit ends the round instead of killing. */
public final class DuelListener implements Listener {

    private final Plugin plugin;
    private final DuelService service;

    public DuelListener(Plugin plugin, DuelService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        UUID victimId = e.getEntity() instanceof Player p ? p.getUniqueId() : null;
        Match victimMatch = victimId == null ? null : service.matchOf(victimId);
        Player attacker = null;
        if (e instanceof EntityDamageByEntityEvent by) {
            Entity d = by.getDamager();
            if (d instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) {
                d = shooter;
            }
            attacker = d instanceof Player pl ? pl : null;
        }
        Match attackerMatch = attacker == null ? null : service.matchOf(attacker.getUniqueId());
        if (victimMatch == null) {
            if (attackerMatch != null && e.getEntity() instanceof Player) {
                e.setCancelled(true);
            }
            return;
        }
        if (attacker != null && attackerMatch != victimMatch) {
            e.setCancelled(true);
            return;
        }
        if (victimMatch.phase() != Match.Phase.FIGHTING) {
            e.setCancelled(true);
            return;
        }
        if (attacker != null) {
            e.setCancelled(false);
        } else if (e.isCancelled()) {
            return;
        }
        Player victim = (Player) e.getEntity();
        if (victim.getHealth() - e.getFinalDamage() <= 0) {
            e.setCancelled(true);
            service.lethal(victim);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Match m = service.matchOf(e.getPlayer().getUniqueId());
        if (m == null) {
            return;
        }
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        Player dead = e.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> service.lethal(dead));
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Match m = service.matchOf(e.getPlayer().getUniqueId());
        if (m != null && m.phase() == Match.Phase.COUNTDOWN && e.hasChangedPosition()) {
            var to = e.getTo().clone();
            to.setX(e.getFrom().getX());
            to.setZ(e.getFrom().getZ());
            to.setY(Math.min(to.getY(), e.getFrom().getY()));
            e.setTo(to);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (!service.inDuel(id) && service.watching(id) == null) {
            return;
        }
        String label = e.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT);
        if (label.contains(":")) {
            label = label.substring(label.indexOf(':') + 1);
        }
        if (label.equals("duel") || label.equals("duels") || e.getPlayer().hasPermission("nexusduels.admin.bypass")) {
            return;
        }
        var blocked = service.settings().blockedCommands();
        if (blocked.contains("*") || blocked.contains(label)) {
            e.setCancelled(true);
            service.messageBlocked(e.getPlayer());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !service.busy(p.getUniqueId())) {
                service.restore(p).thenAccept(back -> {
                    if (back) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> service.messageRestored(p));
                    }
                });
            }
        }, 5L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        service.forfeit(id);
        service.spectatorQuit(id);
        service.clearTransient(id);
    }
}
