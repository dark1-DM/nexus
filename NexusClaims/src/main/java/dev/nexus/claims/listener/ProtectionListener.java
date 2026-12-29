package dev.nexus.claims.listener;

import dev.nexus.core.event.StationUseEvent;
import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimFlag;
import dev.nexus.claims.ClaimService;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.ProtectionRules;
import dev.nexus.claims.TrustLevel;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Vehicle;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Enforces claims: building, block interaction, containers, entities, PvP, explosions, fire, mob griefing,
 * mob spawning and cross-border liquids/pistons/dispensers.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class ProtectionListener implements Listener {

    private final NexusClaims plugin;
    private final Map<UUID, Long> lastDeny = new HashMap<>();

    public ProtectionListener(NexusClaims plugin) {
        this.plugin = plugin;
    }

    private ClaimService claims() {
        return plugin.claims();
    }

    private ProtectionRules rules() {
        return plugin.rules();
    }

    /** The NexusWorld flag that decides the same thing as a trust level. */
    private static String regionFlag(TrustLevel level) {
        return switch (level) {
            case ACCESS -> "interact";
            case CONTAINER -> "containers";
            default -> "build";
        };
    }

    /**
     * True if allowed; otherwise tells the player (rate-limited) and returns false. Where a NexusWorld region sets the
     * matching flag, the region decides (Stage 5: NexusWorld wins over claims).
     */
    private boolean check(Player player, Location at, TrustLevel level) {
        java.util.Optional<Boolean> region = plugin.nexus().regions().state(at, regionFlag(level), player);
        if (region.isPresent()) {
            return region.get();
        }
        Claim c = claims().claimAt(at);
        if (c == null || claims().canDo(player, c, level, at)) {
            return true;
        }
        deny(player, c, "protection." + level.id());
        return false;
    }

    private void deny(Player player, Claim c, String key) {
        long now = System.currentTimeMillis();
        Long last = lastDeny.get(player.getUniqueId());
        if (last != null && now - last < rules().denyMessageCooldownMillis()) {
            return;
        }
        lastDeny.put(player.getUniqueId(), now);
        plugin.messages().send(player, key, Placeholders.of("owner", plugin.ownerName(c), "claim", c.name()));
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.denied", "error"));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastDeny.remove(event.getPlayer().getUniqueId());
        claims().forget(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ blocks

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (!check(event.getPlayer(), event.getBlock().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!check(event.getPlayer(), event.getBlock().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!check(event.getPlayer(), event.getBlock().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!check(event.getPlayer(), event.getBlock().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEntity(PlayerBucketEntityEvent event) {
        if (rules().protectAnimals() && !check(event.getPlayer(), event.getEntity().getLocation(), TrustLevel.CONTAINER)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }
        Player player = event.getPlayer();
        if (event.getAction() == Action.PHYSICAL) {
            TrustLevel need = block.getType() == Material.FARMLAND || block.getType() == Material.TURTLE_EGG
                    || block.getType() == Material.SNIFFER_EGG ? TrustLevel.BUILD : TrustLevel.ACCESS;
            Claim c = claims().claimAt(block.getLocation());
            if (c != null && !claims().canDo(player, c, need, block.getLocation())) {
                event.setCancelled(true); // stepping on plates: no message, it would spam
            }
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Claim c = claims().claimAt(block.getLocation());
        if (c == null) {
            return;
        }
        TrustLevel blockNeed = required(block);
        boolean usesBlock = blockNeed != null && !(player.isSneaking() && hasItem(event.getItem()));
        if (usesBlock && !claims().canDo(player, c, blockNeed, block.getLocation())) {
            event.setCancelled(true);
            deny(player, c, "protection." + blockNeed.id());
            return;
        }
        ItemStack item = event.getItem();
        if (!usesBlock && item != null && rules().buildItems().contains(item.getType())) {
            Location target = block.getRelative(event.getBlockFace()).getLocation();
            if (!claims().canDo(player, c, TrustLevel.BUILD, block.getLocation())
                    || !claims().canDo(player, target, TrustLevel.BUILD)) {
                event.setCancelled(true);
                deny(player, c, "protection.build");
            }
        }
    }

    private static boolean hasItem(ItemStack item) {
        return item != null && !item.getType().isAir();
    }

    /** Trust needed to right-click a block, or null if anyone may. */
    private TrustLevel required(Block block) {
        Material m = block.getType();
        ProtectionRules r = rules();
        if (r.alwaysAllowed().contains(m)) {
            return null;
        }
        if (r.buildBlocks().contains(m)) {
            return TrustLevel.BUILD;
        }
        if (r.containerBlocks().contains(m) || block.getState(false) instanceof InventoryHolder) {
            return TrustLevel.CONTAINER;
        }
        return m.isInteractable() ? TrustLevel.ACCESS : null;
    }

    /** Brewing and cooking stations hold what their users put in them, so they need the same trust as a chest. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onStationUse(StationUseEvent event) {
        if (!check(event.player(), event.block().getLocation(), TrustLevel.CONTAINER)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onLectern(PlayerTakeLecternBookEvent event) {
        if (!check(event.getPlayer(), event.getLectern().getLocation(), TrustLevel.CONTAINER)) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ entities

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        TrustLevel need = entityLevel(event.getRightClicked());
        if (need != null && !check(event.getPlayer(), event.getRightClicked().getLocation(), need)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (!check(event.getPlayer(), event.getRightClicked().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent event) {
        if (rules().protectAnimals() && !check(event.getPlayer(), event.getEntity().getLocation(), TrustLevel.CONTAINER)) {
            event.setCancelled(true);
        }
    }

    /** Trust needed to interact with or damage an entity, or null if anyone may. */
    private TrustLevel entityLevel(Entity e) {
        if (e instanceof Hanging || e instanceof ArmorStand) {
            return TrustLevel.BUILD;
        }
        if (e instanceof AbstractVillager) {
            return rules().protectVillagers() ? TrustLevel.CONTAINER : null;
        }
        if (e instanceof Vehicle && !(e instanceof Animals)) {
            return e instanceof RideableMinecart ? TrustLevel.ACCESS : TrustLevel.CONTAINER;
        }
        if (e instanceof Animals) {
            return rules().protectAnimals() ? TrustLevel.CONTAINER : null;
        }
        return null;
    }

    /** The player behind a damager (directly, by projectile, by primed TNT or by lingering potion), or null. */
    private static Player playerBehind(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        ProjectileSource src = null;
        if (damager instanceof Projectile proj) {
            src = proj.getShooter();
        } else if (damager instanceof AreaEffectCloud cloud) {
            src = cloud.getSource();
        } else if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        return src instanceof Player p ? p : null;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        Player attacker = playerBehind(event.getDamager());
        if (victim instanceof Player target) {
            if (attacker == null || attacker.equals(target)) {
                return;
            }
            if (plugin.nexus().regions().state(target.getLocation(), "pvp", null).isPresent()
                    || plugin.nexus().regions().state(attacker.getLocation(), "pvp", null).isPresent()) {
                return; // a NexusWorld region decides PvP here
            }
            Claim at = claims().claimAt(target.getLocation());
            Claim from = claims().claimAt(attacker.getLocation());
            if ((at != null && !at.flag(ClaimFlag.PVP)) || (from != null && !from.flag(ClaimFlag.PVP))) {
                event.setCancelled(true);
                deny(attacker, at != null ? at : from, "protection.pvp");
            }
            return;
        }
        if (victim instanceof Monster) {
            return;
        }
        Claim c = claims().claimAt(victim.getLocation());
        if (c == null) {
            return;
        }
        TrustLevel need = entityLevel(victim);
        if (need == null) {
            return;
        }
        if (attacker == null) {
            // explosions and mobs hitting frames, stands and animals
            if (!(event.getDamager() instanceof Projectile) && !c.flag(ClaimFlag.EXPLOSIONS)
                    && (event.getCause() == org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || event.getCause() == org.bukkit.event.entity.EntityDamageEvent.DamageCause.BLOCK_EXPLOSION)
                    && (victim instanceof Hanging || victim instanceof ArmorStand)) {
                event.setCancelled(true);
            }
            return;
        }
        if (!claims().canDo(attacker, c, need)) {
            event.setCancelled(true);
            deny(attacker, c, "protection." + need.id());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent event) {
        Player p = event.getAttacker() == null ? null : playerBehind(event.getAttacker());
        TrustLevel need = entityLevel(event.getVehicle());
        if (p != null && need != null && !check(p, event.getVehicle().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        Player p = event.getAttacker() == null ? null : playerBehind(event.getAttacker());
        if (p != null && !check(p, event.getVehicle().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent event) {
        Claim c = claims().claimAt(event.getEntity().getLocation());
        if (c == null) {
            return;
        }
        if (event instanceof HangingBreakByEntityEvent byEntity) {
            Player p = byEntity.getRemover() == null ? null : playerBehind(byEntity.getRemover());
            if (p != null) {
                if (!claims().canDo(p, c, TrustLevel.BUILD)) {
                    event.setCancelled(true);
                    deny(p, c, "protection.build");
                }
                return;
            }
            if (byEntity.getRemover() != null && !c.flag(ClaimFlag.MOB_GRIEFING)) {
                event.setCancelled(true);
                return;
            }
        }
        if (event.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION && !c.flag(ClaimFlag.EXPLOSIONS)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        if (event.getPlayer() != null && !check(event.getPlayer(), event.getEntity().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        if (event.getPlayer() != null && !check(event.getPlayer(), event.getEntity().getLocation(), TrustLevel.BUILD)) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ world

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        filterExplosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        filterExplosion(event.blockList());
    }

    private void filterExplosion(List<Block> blocks) {
        blocks.removeIf(b -> {
            Claim c = claims().claimAt(b.getLocation());
            return c != null && !c.flag(ClaimFlag.EXPLOSIONS);
        });
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        if (event.getSource().getType() == Material.FIRE || event.getSource().getType() == Material.SOUL_FIRE) {
            Claim c = claims().claimAt(event.getBlock().getLocation());
            if (c != null && !c.flag(ClaimFlag.FIRE_SPREAD)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        Claim c = claims().claimAt(event.getBlock().getLocation());
        if (c != null && !c.flag(ClaimFlag.FIRE_SPREAD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        Claim c = claims().claimAt(event.getBlock().getLocation());
        if (c == null) {
            return;
        }
        Player p = event.getPlayer();
        if (p == null && event.getIgnitingEntity() != null) {
            p = playerBehind(event.getIgnitingEntity());
        }
        if (p != null) {
            if (!claims().canDo(p, c, TrustLevel.BUILD)) {
                event.setCancelled(true);
                deny(p, c, "protection.build");
            }
            return;
        }
        BlockIgniteEvent.IgniteCause cause = event.getCause();
        if ((cause == BlockIgniteEvent.IgniteCause.SPREAD || cause == BlockIgniteEvent.IgniteCause.LAVA
                || cause == BlockIgniteEvent.IgniteCause.FIREBALL || cause == BlockIgniteEvent.IgniteCause.EXPLOSION)
                && !c.flag(ClaimFlag.FIRE_SPREAD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        Entity e = event.getEntity();
        if (e instanceof Player || e instanceof FallingBlock) {
            return;
        }
        Claim c = claims().claimAt(event.getBlock().getLocation());
        if (c == null) {
            return;
        }
        Player shooter = e instanceof Projectile proj && proj.getShooter() instanceof Player p ? p : null;
        if (shooter != null) {
            if (!claims().canDo(shooter, c, TrustLevel.BUILD)) {
                event.setCancelled(true);
            }
            return;
        }
        if (!c.flag(ClaimFlag.MOB_GRIEFING)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityTrample(EntityInteractEvent event) {
        if (event.getEntity() instanceof Projectile proj) {
            projectileActivates(event, proj);
            return;
        }
        if (event.getBlock().getType() != Material.FARMLAND && event.getBlock().getType() != Material.TURTLE_EGG) {
            return;
        }
        Claim c = claims().claimAt(event.getBlock().getLocation());
        if (c != null && !c.flag(ClaimFlag.MOB_GRIEFING)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof Monster)) {
            return;
        }
        CreatureSpawnEvent.SpawnReason reason = event.getSpawnReason();
        if (reason != CreatureSpawnEvent.SpawnReason.NATURAL && reason != CreatureSpawnEvent.SpawnReason.PATROL
                && reason != CreatureSpawnEvent.SpawnReason.REINFORCEMENTS) {
            return;
        }
        Claim c = claims().claimAt(event.getLocation());
        if (c != null && !c.flag(ClaimFlag.MOB_SPAWNING)) {
            event.setCancelled(true);
        }
    }

    /**
     * Arrows and other projectiles pressing buttons, pressure plates and tripwires (Stage 5 fix): the shooter needs
     * access trust in the claim; projectiles without a player shooter (dispensers, skeletons) only work when they came
     * from inside the same claim.
     */
    private void projectileActivates(EntityInteractEvent event, Projectile proj) {
        Claim c = claims().claimAt(event.getBlock().getLocation());
        if (c == null) {
            return;
        }
        if (proj.getShooter() instanceof Player shooter) {
            if (!claims().canDo(shooter, c, TrustLevel.ACCESS)) {
                event.setCancelled(true);
                deny(shooter, c, "protection." + TrustLevel.ACCESS.id());
            }
            return;
        }
        Location origin = proj.getOrigin();
        if (origin == null || claims().claimAt(origin) != c) {
            event.setCancelled(true);
        }
    }

    /** Hoppers (and hopper minecarts) pulling items out of a claimed container from outside the claim (Stage 5 fix). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        Location source = event.getSource().getLocation();
        Location dest = event.getDestination().getLocation();
        if (source == null || dest == null || source.getWorld() != dest.getWorld()) {
            return;
        }
        if (crosses(source, dest) || crosses(dest, source)) {
            event.setCancelled(true);
        }
    }

    /** Trees and huge mushrooms growing from outside into a claim (Stage 5 fix): blocks inside other claims are dropped. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onGrow(StructureGrowEvent event) {
        Location origin = event.getLocation();
        Player p = event.getPlayer();
        event.getBlocks().removeIf(state -> {
            Location at = state.getLocation();
            if (p != null) {
                Claim c = claims().claimAt(at);
                return c != null && !claims().canDo(p, c, TrustLevel.BUILD);
            }
            return crossesAnyChunk(origin, at);
        });
    }

    /** Like {@link #crosses} but also for blocks in the same chunk column check (structures span chunks freely). */
    private boolean crossesAnyChunk(Location from, Location to) {
        Claim target = claims().claimAt(to);
        if (target == null) {
            return false;
        }
        Claim source = claims().claimAt(from);
        if (source == null) {
            return true;
        }
        return source != target && (source.owner() == null ? target.owner() != null : !source.owner().equals(target.owner()));
    }

    /** Fishing rods pulling animals, villagers, frames and stands out of a claim (Stage 5 fix). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_ENTITY || event.getCaught() == null
                || event.getCaught() instanceof Player) {
            return;
        }
        Entity caught = event.getCaught();
        TrustLevel need = entityLevel(caught);
        if (caught instanceof org.bukkit.entity.Item || need == null) {
            return;
        }
        if (!check(event.getPlayer(), caught.getLocation(), need)) {
            event.setCancelled(true);
            if (event.getHook() != null) {
                event.getHook().remove();
            }
        }
    }

    /** True when moving something from {@code from} into {@code to} crosses into a claim it doesn't belong to. */
    private boolean crosses(Location from, Location to) {
        if ((from.getBlockX() >> 4) == (to.getBlockX() >> 4) && (from.getBlockZ() >> 4) == (to.getBlockZ() >> 4)) {
            return false;
        }
        Claim target = claims().claimAt(to);
        if (target == null) {
            return false;
        }
        Claim source = claims().claimAt(from);
        if (source == null) {
            return true;
        }
        return source != target && (source.owner() == null ? target.owner() != null : !source.owner().equals(target.owner()));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        if (rules().crossBorderLiquids() && crosses(event.getBlock().getLocation(), event.getToBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!rules().crossBorderPistons()) {
            return;
        }
        Location piston = event.getBlock().getLocation();
        BlockFace dir = event.getDirection();
        if (crosses(piston, event.getBlock().getRelative(dir).getLocation())) {
            event.setCancelled(true);
            return;
        }
        for (Block b : event.getBlocks()) {
            if (crosses(piston, b.getLocation()) || crosses(piston, b.getRelative(dir).getLocation())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!rules().crossBorderPistons()) {
            return;
        }
        Location piston = event.getBlock().getLocation();
        for (Block b : event.getBlocks()) {
            if (crosses(piston, b.getLocation())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (!(event.getBlock().getBlockData() instanceof Directional d)) {
            return;
        }
        Location from = event.getBlock().getLocation();
        if (crosses(from, event.getBlock().getRelative(d.getFacing()).getLocation())) {
            event.setCancelled(true);
        }
    }

}
