package dev.nexus.spawn.listener;

import dev.nexus.core.message.Placeholders;
import dev.nexus.spawn.NexusSpawn;
import dev.nexus.spawn.SpawnProtection;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/** First-join and join teleports, join/quit messages, respawning at spawn, void rescue and spawn protection. */
public final class SpawnListener implements Listener {

    private final NexusSpawn plugin;
    private final SpawnProtection protection;

    public SpawnListener(NexusSpawn plugin) {
        this.plugin = plugin;
        this.protection = plugin.protection();
    }

    private Placeholders ph(Player p) {
        return Placeholders.create().add("player", p.getName()).add("online", plugin.getServer().getOnlinePlayers().size())
                .add("max", plugin.getServer().getMaxPlayers())
                .add("unique", plugin.getServer().getOfflinePlayers().length);
    }

    /** A message component, or null when the message is disabled (""), for vanilla join/quit messages. */
    private Component line(String key, Placeholders ph, Player viewer) {
        if (plugin.messages().raw(key).isEmpty()) {
            return null;
        }
        return plugin.messages().get(key, ph, viewer);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        boolean first = !p.hasPlayedBefore();
        Placeholders ph = ph(p);
        if (plugin.nexus().permissions().has(p, "nexusspawn.silent")) {
            event.joinMessage(null);
        } else if (plugin.settingsFile().getBoolean("messages.join-quit-enabled", true)) {
            event.joinMessage(line(first ? "join.first-join" : "join.join", ph, null));
        }
        if (first && plugin.settingsFile().getBoolean("first-join.teleport", true)) {
            Location to = plugin.spawns().firstJoinTarget(p);
            if (to != null) {
                p.teleport(to);
            }
        } else if (!first && plugin.settingsFile().getBoolean("join.teleport-to-spawn", false)
                && !plugin.nexus().permissions().has(p, "nexusspawn.bypass.join-teleport")) {
            Location to = plugin.spawns().target(p);
            if (to != null) {
                p.teleport(to);
            }
        }
        plugin.messages().send(p, first ? "welcome.first-join" : "welcome.join", ph);
        if (first && plugin.onboarding().enabled()
                && !plugin.nexus().permissions().has(p, "nexusspawn.bypass.onboarding")) {
            plugin.onboarding().start(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (plugin.nexus().permissions().has(p, "nexusspawn.silent")) {
            event.quitMessage(null);
        } else if (plugin.settingsFile().getBoolean("messages.join-quit-enabled", true)) {
            Placeholders ph = ph(p).add("online", Math.max(0, plugin.getServer().getOnlinePlayers().size() - 1));
            event.quitMessage(line("join.quit", ph, null));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        if (!plugin.settingsFile().getBoolean("respawn.at-spawn", true)) {
            return;
        }
        boolean home = event.isBedSpawn() || event.isAnchorSpawn();
        if (home && !plugin.settingsFile().getBoolean("respawn.ignore-beds", false)) {
            return;
        }
        Location to = plugin.spawns().target(event.getPlayer());
        if (to != null) {
            event.setRespawnLocation(to);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (!plugin.settingsFile().getBoolean("void-rescue.enabled", true) || to.getWorld() == null
                || to.getBlockY() >= to.getWorld().getMinHeight() - plugin.settingsFile().getInt("void-rescue.depth", 10)) {
            return;
        }
        if (!plugin.settingsFile().getStringList("void-rescue.worlds").isEmpty()
                && !plugin.settingsFile().getStringList("void-rescue.worlds").contains(to.getWorld().getName())) {
            return;
        }
        Location spawn = plugin.spawns().target(event.getPlayer());
        if (spawn != null) {
            event.getPlayer().setFallDistance(0);
            event.setTo(spawn);
            plugin.messages().send(event.getPlayer(), "spawn.void-rescue");
        }
    }

    // ---------------------------------------------------------------- protection

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (!protection.canBuild(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "protection.build");
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!protection.canBuild(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "protection.build");
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        if (!protection.canBuild(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "protection.build");
        }
    }

    /** PvP first (so the attacker gets a message), then all other damage to players. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || !protection.flag("pvp") || !protection.inside(victim.getLocation())) {
            return;
        }
        Entity damager = event.getDamager();
        Player attacker = damager instanceof Player p ? p
                : damager instanceof Projectile proj && proj.getShooter() instanceof Player p ? p : null;
        if (attacker != null) {
            event.setCancelled(true);
            plugin.messages().send(attacker, "protection.pvp");
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p && protection.flag("damage") && protection.inside(p.getLocation())
                && event.getCause() != EntityDamageEvent.DamageCause.VOID && event.getCause() != EntityDamageEvent.DamageCause.KILL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (protection.flag("hunger") && event.getFoodLevel() < event.getEntity().getFoodLevel()
                && protection.inside(event.getEntity().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMobSpawn(CreatureSpawnEvent event) {
        CreatureSpawnEvent.SpawnReason r = event.getSpawnReason();
        boolean natural = r == CreatureSpawnEvent.SpawnReason.NATURAL || r == CreatureSpawnEvent.SpawnReason.REINFORCEMENTS
                || r == CreatureSpawnEvent.SpawnReason.PATROL || r == CreatureSpawnEvent.SpawnReason.RAID;
        if (natural && event.getEntity() instanceof org.bukkit.entity.Enemy && protection.flag("hostile-mobs")
                && protection.inside(event.getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        if (protection.flag("explosions")) {
            event.blockList().removeIf(b -> protection.inside(b.getLocation()));
        }
    }
}
