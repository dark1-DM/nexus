package dev.nexus.combat.listener;

import dev.nexus.combat.CombatService;
import dev.nexus.combat.CombatSettings;
import dev.nexus.combat.NexusCombat;
import dev.nexus.combat.event.CombatUntagEvent;
import dev.nexus.core.message.Placeholders;
import org.bukkit.command.Command;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;

import java.util.Locale;

/** Tags players in PvP, enforces the rules while tagged, PvP toggles and combat logging. */
public final class CombatListener implements Listener {

    private final NexusCombat plugin;
    private final CombatService combat;

    public CombatListener(NexusCombat plugin) {
        this.plugin = plugin;
        this.combat = plugin.combat();
    }

    /** The player responsible for the damage: the damager itself, a projectile's shooter, TNT's igniter, a pet's owner. */
    static Player responsiblePlayer(Entity damager, boolean projectiles) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile projectile && projectiles && projectile.getShooter() instanceof Player p) {
            return p;
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) {
            return p;
        }
        if (damager instanceof Tameable pet && pet.getOwner() instanceof Player p && p.isOnline()) {
            return p;
        }
        return null;
    }

    /** PvP toggles and new-player protection: runs after claims (LOW) so a claim message wins. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = responsiblePlayer(event.getDamager(), true);
        if (attacker == null || attacker.equals(victim) || combat.settings().worldDisabled(victim.getWorld().getName())) {
            return;
        }
        CombatSettings s = combat.settings();
        if (s.safeZones() && s.safeBlockPvp()) {
            String zone = plugin.zones().zoneAt(victim.getLocation());
            if (zone == null) {
                zone = plugin.zones().zoneAt(attacker.getLocation());
            }
            if (zone != null) {
                event.setCancelled(true);
                plugin.messages().send(attacker, "safezone.no-pvp", Placeholders.of("zone", zone, "player", victim.getName()));
                return;
            }
        }
        CombatService.Block block = combat.canFight(attacker, victim);
        if (block == CombatService.Block.NONE) {
            return;
        }
        event.setCancelled(true);
        String key = switch (block) {
            case ATTACKER_PVP_OFF -> "pvp.you-have-pvp-off";
            case VICTIM_PVP_OFF -> "pvp.target-has-pvp-off";
            case ATTACKER_PROTECTED -> "protection.you-are-protected";
            case VICTIM_PROTECTED -> "protection.target-protected";
            default -> null;
        };
        long minutes = block == CombatService.Block.ATTACKER_PROTECTED ? combat.protectionMinutesLeft(attacker)
                : combat.protectionMinutesLeft(victim);
        plugin.messages().send(attacker, key, Placeholders.of("player", victim.getName(),
                "time", plugin.nexus().time().formatSeconds(minutes * 60)));
    }

    /** Tags after every other plugin has decided, so cancelled hits (claims, toggles) never tag. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        CombatSettings s = combat.settings();
        if (event.getEntity() instanceof Player victim) {
            if (s.worldDisabled(victim.getWorld().getName())) {
                return;
            }
            Player attacker = responsiblePlayer(event.getDamager(), s.tagOnProjectiles());
            if (attacker != null && !attacker.equals(victim)) {
                combat.tag(attacker, victim);
                if (s.tagVictim()) {
                    combat.tag(victim, attacker);
                }
            } else if (attacker == null && s.tagOnMobDamage() && event.getDamager() instanceof Monster) {
                combat.tag(victim, null, s.mobTagSeconds());
            }
        } else if (s.tagOnMobDamage() && event.getEntity() instanceof Monster
                && responsiblePlayer(event.getDamager(), s.tagOnProjectiles()) instanceof Player attacker
                && !s.worldDisabled(attacker.getWorld().getName())) {
            combat.tag(attacker, null, s.mobTagSeconds());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        CombatSettings s = combat.settings();
        if (!s.blockCommands() || !combat.isTagged(player.getUniqueId())
                || plugin.nexus().permissions().has(player, "nexuscombat.bypass.commands")) {
            return;
        }
        String line = event.getMessage().substring(1).trim().toLowerCase(Locale.ROOT);
        if (line.isEmpty()) {
            return;
        }
        String label = line.split(" ", 2)[0];
        String rest = line.substring(label.length());
        String bare = label.contains(":") ? label.substring(label.indexOf(':') + 1) : label;
        Command known = plugin.getServer().getCommandMap().getCommand(bare);
        boolean listed = matches(s, bare + rest) || (known != null && matches(s, known.getName().toLowerCase(Locale.ROOT) + rest));
        if (known != null && !listed) {
            for (String alias : known.getAliases()) {
                if (matches(s, alias.toLowerCase(Locale.ROOT) + rest)) {
                    listed = true;
                    break;
                }
            }
        }
        boolean blocked = s.commandWhitelist() != listed;
        if (blocked) {
            event.setCancelled(true);
            plugin.messages().send(player, "tag.command-blocked", Placeholders.of("command", "/" + label,
                    "seconds", (combat.remainingMillis(player.getUniqueId()) + 999) / 1000));
        }
    }

    private static boolean matches(CombatSettings s, String line) {
        for (String entry : s.commands()) {
            if (line.equals(entry) || line.startsWith(entry + " ")) {
                return true;
            }
        }
        return false;
    }

    /** True when a tagged player may not go from {@code from} into a safe zone at {@code to}. */
    private boolean entryBlocked(Player player, Location from, Location to) {
        CombatSettings s = combat.settings();
        if (!s.safeZones() || !s.safeBlockEntry() || to == null || !combat.isTagged(player.getUniqueId())
                || plugin.nexus().permissions().has(player, "nexuscombat.bypass.safezone")) {
            return false;
        }
        return plugin.zones().isSafe(to) && !plugin.zones().isSafe(from);
    }

    private void entryMessage(Player player) {
        plugin.messages().send(player, "safezone.entry-blocked",
                Placeholders.of("seconds", (combat.remainingMillis(player.getUniqueId()) + 999) / 1000));
    }

    /**
     * Tagged players can't walk into a safe zone. Only moves to another block are checked. The move is cancelled the
     * normal way (the player stays where they were), which anti-cheat plugins treat like any other cancelled move;
     * NexusCombat never changes velocity.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) {
            return;
        }
        if (entryBlocked(event.getPlayer(), from, to)) {
            event.setCancelled(true);
            entryMessage(event.getPlayer());
        }
    }

    /** Riding into a safe zone while tagged: the player is dismounted at the edge. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onVehicleMove(VehicleMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) {
            return;
        }
        for (Entity passenger : event.getVehicle().getPassengers()) {
            if (passenger instanceof Player player && entryBlocked(player, from, to)) {
                event.getVehicle().removePassenger(player);
                event.getVehicle().teleport(from);
                entryMessage(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.UNKNOWN && event.getCause() != PlayerTeleportEvent.TeleportCause.DISMOUNT
                && entryBlocked(player, event.getFrom(), event.getTo())) {
            event.setCancelled(true);
            entryMessage(player);
            return;
        }
        if (!combat.isTagged(player.getUniqueId()) || plugin.nexus().permissions().has(player, "nexuscombat.bypass.teleport")) {
            return;
        }
        CombatSettings s = combat.settings();
        boolean block = switch (event.getCause()) {
            case ENDER_PEARL -> !s.allowEnderPearls();
            case COMMAND -> s.blockTeleports();
            default -> false;
        };
        if (block) {
            event.setCancelled(true);
            plugin.messages().send(player, "tag.teleport-blocked",
                    Placeholders.of("seconds", (combat.remainingMillis(player.getUniqueId()) + 999) / 1000));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlight(PlayerToggleFlightEvent event) {
        Player player = event.getPlayer();
        if (event.isFlying() && combat.settings().blockFlight() && combat.isTagged(player.getUniqueId())
                && !plugin.nexus().permissions().has(player, "nexuscombat.bypass.flight")) {
            event.setCancelled(true);
            plugin.messages().send(player, "tag.flight-blocked");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (event.isGliding() && event.getEntity() instanceof Player player && combat.settings().blockElytra()
                && combat.isTagged(player.getUniqueId()) && !plugin.nexus().permissions().has(player, "nexuscombat.bypass.flight")) {
            event.setCancelled(true);
            plugin.messages().send(player, "tag.elytra-blocked");
        }
    }

    /** Items in while-tagged.blocked-items can't be used (right-click) while tagged. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        if (event.getItem() == null || event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (itemBlocked(event.getPlayer(), event.getItem().getType())) {
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            itemMessage(event.getPlayer(), event.getItem().getType());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (itemBlocked(event.getPlayer(), event.getItem().getType())) {
            event.setCancelled(true);
            itemMessage(event.getPlayer(), event.getItem().getType());
        }
    }

    private boolean itemBlocked(Player player, Material type) {
        return combat.settings().blockedItems().contains(type) && combat.isTagged(player.getUniqueId())
                && !plugin.nexus().permissions().has(player, "nexuscombat.bypass.items");
    }

    private void itemMessage(Player player, Material type) {
        plugin.messages().send(player, "tag.item-blocked", Placeholders.of("item", type.getKey().getKey().replace('_', ' '),
                "seconds", (combat.remainingMillis(player.getUniqueId()) + 999) / 1000));
    }

    /** Longer ender pearl cooldown while tagged (while-tagged.ender-pearl-cooldown-seconds). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPearl(ProjectileLaunchEvent event) {
        int seconds = combat.settings().pearlCooldownSeconds();
        if (seconds <= 0 || !(event.getEntity() instanceof EnderPearl pearl) || !(pearl.getShooter() instanceof Player player)
                || !combat.isTagged(player.getUniqueId())) {
            return;
        }
        // After vanilla has set its own cooldown for this throw.
        plugin.getServer().getScheduler().runTask(plugin, () -> player.setCooldown(Material.ENDER_PEARL, seconds * 20));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        combat.untag(event.getPlayer(), false, CombatUntagEvent.Reason.DEATH);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        combat.load(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        CombatSettings s = combat.settings();
        boolean kicked = event.getReason() == PlayerQuitEvent.QuitReason.KICKED;
        // Never punish when the server shuts down or restarts (everyone is kicked then).
        if (combat.isTagged(player.getUniqueId()) && s.punishLogout() && (!kicked || s.punishOnKick())
                && !plugin.serverStopping() && plugin.isEnabled()
                && !plugin.nexus().permissions().has(player, "nexuscombat.bypass.logout")) {
            plugin.combatLogged(player, kicked);
        }
        combat.untag(player, false, CombatUntagEvent.Reason.LOGOUT);
        combat.forget(player.getUniqueId());
    }
}
