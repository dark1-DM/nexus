package dev.nexus.mounts.event;

import dev.nexus.core.message.Placeholders;
import dev.nexus.mounts.MountService;
import dev.nexus.mounts.NexusMounts;
import org.bukkit.Bukkit;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityMountEvent;

import java.util.UUID;

public final class MountListener implements Listener {

    private final NexusMounts plugin;
    private final MountService service;

    public MountListener(NexusMounts plugin, MountService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        service.load(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        service.unload(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        service.dismiss(e.getEntity().getUniqueId());
    }

    /** Getting off a summoned mount sends it home; a locked horse can only be ridden by its owner and the people they trust. */
    @EventHandler(ignoreCancelled = true)
    public void onDismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p) {
            UUID owner = service.ownerOf(e.getDismounted());
            if (owner != null && owner.equals(p.getUniqueId())) {
                Entity gone = e.getDismounted();
                Bukkit.getScheduler().runTask(plugin, () -> {
                    // a replaced mount fires this too: only send home the one that is still the current mount
                    if (owner.equals(service.ownerOf(gone))) {
                        service.dismiss(owner);
                    }
                });
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMount(EntityMountEvent e) {
        if (!(e.getEntity() instanceof Player p)) {
            return;
        }
        UUID owner = service.ownerOf(e.getMount());
        if (service.isMountEntity(e.getMount()) && (owner == null || !owner.equals(p.getUniqueId()))) {
            e.setCancelled(true);
            return;
        }
        if (!service.mayUse(e.getMount(), p)) {
            e.setCancelled(true);
            plugin.messages().send(p, "locked");
            return;
        }
        if (e.getMount() instanceof AbstractHorse && owner == null && plugin.nexus().regions().denies(e.getMount().getLocation(), "mounts-ride", p)) {
            e.setCancelled(true);
            plugin.messages().send(p, "summon.region");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent e) {
        Entity target = e.getRightClicked();
        if (target instanceof AbstractHorse && !service.mayUse(target, e.getPlayer())) {
            e.setCancelled(true);
            plugin.messages().send(e.getPlayer(), "locked");
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        Entity victim = e.getEntity();
        if (!(victim instanceof AbstractHorse horse)) {
            return;
        }
        Entity damager = e instanceof EntityDamageByEntityEvent be ? be.getDamager() : null;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Entity s) {
            damager = s;
        }
        if (service.isMountEntity(victim)) {
            UUID owner = service.ownerOf(victim);
            if (owner == null) {
                e.setCancelled(true);
                return;
            }
            boolean mob = damager instanceof Mob && !service.isMountEntity(damager);
            boolean environment = damager == null && e.getCause() != EntityDamageEvent.DamageCause.FALL;
            if (!mob && !environment) {
                e.setCancelled(true); // players and falls cannot hurt a summoned mount
                return;
            }
            var out = service.outOf(owner);
            if (out.isPresent() && e.getFinalDamage() >= horse.getHealth()) {
                e.setCancelled(true);
                Player p = Bukkit.getPlayer(owner);
                if (p != null) {
                    service.down(p, out.get());
                }
            }
            return;
        }
        if (damager instanceof Player p && !service.mayUse(victim, p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeathOfHorse(EntityDeathEvent e) {
        if (service.isMountEntity(e.getEntity())) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        } else {
            service.forgetLock(e.getEntity().getUniqueId());
        }
    }

    /** F while riding your own mount: dash. The item swap is cancelled so nothing moves between hands. */
    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (service.outOf(p.getUniqueId()).isEmpty() || !p.isInsideVehicle()) {
            return;
        }
        e.setCancelled(true);
        if (!service.dash(p)) {
            plugin.messages().send(p, "dash.tired", Placeholders.of("stamina", service.stamina(p.getUniqueId())));
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        int n = service.purgeStray(e.getEntities());
        if (n > 0) {
            plugin.getLogger().info("Removed " + n + " leftover mount entities in a loading chunk.");
        }
    }
}
