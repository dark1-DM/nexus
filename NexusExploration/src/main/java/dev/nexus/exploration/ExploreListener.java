package dev.nexus.exploration;

import dev.nexus.core.message.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

public final class ExploreListener implements Listener {

    private final NexusExploration plugin;
    private final ExplorationService service;
    private final TreasureMaps maps;

    public ExploreListener(NexusExploration plugin, ExplorationService service, TreasureMaps maps) {
        this.plugin = plugin;
        this.service = service;
        this.maps = maps;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        service.load(p).exceptionally(t -> {
            plugin.getLogger().warning("Could not load discoveries of " + p.getName() + ": " + t.getMessage());
            return null;
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.unload(event.getPlayer().getUniqueId());
        maps.stop(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player p = event.getPlayer();
        Action a = event.getAction();
        if (a == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
            var b = event.getClickedBlock();
            var def = service.relicAt(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
            if (def.isPresent()) {
                event.setCancelled(true);
                takeRelic(p, def.get());
                return;
            }
        }
        if (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK) {
            var target = maps.targetOf(p.getInventory().getItemInMainHand());
            if (target != null) {
                event.setCancelled(true);
                if (!maps.start(p, target, plugin.messages())) {
                    plugin.messages().send(p, "treasure.bad-world");
                }
            }
        }
    }

    private void takeRelic(Player p, Catalog.RelicDef def) {
        service.claim(p, def.id()).thenAccept(result -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            var ph = Placeholders.create().parsed("name", def.name()).add("player", p.getName());
            switch (result) {
                case OK -> {
                    service.deliver(p, def);
                    plugin.messages().send(p, "relic.taken", ph);
                    if (service.settings().relicBroadcast()) {
                        plugin.messages().broadcast("relic.broadcast", ph);
                    }
                    plugin.nexus().sounds().play(p, "success");
                }
                case TAKEN -> plugin.messages().send(p, "relic.gone", ph);
                case LOADING -> plugin.messages().send(p, "relic.loading");
                default -> plugin.messages().send(p, "relic.gone", ph);
            }
        }));
    }

    /** Called by the plugin's timer: look at every player's surroundings. */
    public void checkAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            service.check(p);
        }
    }

    /** A faint glimmer where an unclaimed relic waits, shown only to players close by. */
    public void shimmer() {
        int radius = service.settings().relicParticleRadius();
        if (radius <= 0) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            for (var r : service.unclaimedNear(l.getWorld().getName(), l.getX(), l.getZ(), radius)) {
                p.spawnParticle(Particle.ENCHANT, r.x() + 0.5, r.y() + 1.2, r.z() + 0.5, 6, 0.3, 0.3, 0.3, 0.4);
            }
        }
    }
}
