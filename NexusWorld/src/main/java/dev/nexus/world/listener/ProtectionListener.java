package dev.nexus.world.listener;

import dev.nexus.core.event.StationUseEvent;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.region.RegionFlag;
import dev.nexus.world.region.RegionManager;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Animals;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Golem;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Vehicle;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

import java.util.EnumSet;
import java.util.Set;

/**
 * Enforces region flags. Runs at LOW priority so other plugins (NexusClaims, NexusCombat) see the cancelled event:
 * NexusClaims leaves land a region decides to NexusWorld, and NexusCombat never tags for a blocked hit.
 */
public final class ProtectionListener implements Listener {

    /** Spawn reasons the mob-spawning flags block (eggs, commands and plugins are never blocked). */
    static final Set<CreatureSpawnEvent.SpawnReason> NATURAL = EnumSet.of(
            CreatureSpawnEvent.SpawnReason.NATURAL, CreatureSpawnEvent.SpawnReason.SPAWNER,
            CreatureSpawnEvent.SpawnReason.JOCKEY, CreatureSpawnEvent.SpawnReason.MOUNT,
            CreatureSpawnEvent.SpawnReason.PATROL, CreatureSpawnEvent.SpawnReason.RAID,
            CreatureSpawnEvent.SpawnReason.REINFORCEMENTS, CreatureSpawnEvent.SpawnReason.VILLAGE_INVASION,
            CreatureSpawnEvent.SpawnReason.TRAP, CreatureSpawnEvent.SpawnReason.LIGHTNING,
            CreatureSpawnEvent.SpawnReason.NETHER_PORTAL, CreatureSpawnEvent.SpawnReason.SILVERFISH_BLOCK,
            CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER);

    private final NexusWorld plugin;
    private final RegionManager regions;
    private final Set<Material> interactBlocks = EnumSet.noneOf(Material.class);
    private final Set<Material> buildItems = EnumSet.noneOf(Material.class);

    public ProtectionListener(NexusWorld plugin) {
        this.plugin = plugin;
        this.regions = plugin.regions();
        for (Tag<Material> tag : java.util.List.of(Tag.DOORS, Tag.TRAPDOORS, Tag.FENCE_GATES, Tag.BUTTONS,
                Tag.PRESSURE_PLATES, Tag.BEDS, Tag.ANVIL, Tag.FLOWER_POTS, Tag.CANDLE_CAKES, Tag.CAMPFIRES, Tag.CAULDRONS)) {
            interactBlocks.addAll(tag.getValues());
        }
        interactBlocks.addAll(EnumSet.of(Material.LEVER, Material.REPEATER, Material.COMPARATOR,
                Material.DAYLIGHT_DETECTOR, Material.NOTE_BLOCK, Material.BELL, Material.CAKE, Material.COMPOSTER,
                Material.RESPAWN_ANCHOR, Material.BEACON, Material.CRAFTING_TABLE, Material.ENCHANTING_TABLE,
                Material.GRINDSTONE, Material.STONECUTTER, Material.LOOM, Material.CARTOGRAPHY_TABLE,
                Material.SMITHING_TABLE, Material.DRAGON_EGG, Material.CHISELED_BOOKSHELF, Material.DECORATED_POT));
        buildItems.addAll(dev.nexus.core.item.MaterialPatterns.expand(
                plugin.settingsFile().getStringList("protection.build-items"), plugin.getLogger(), "protection.build-items"));
    }

    private boolean denied(Player player, Location loc, RegionFlag flag) {
        if (regions.allows(loc, flag, player)) {
            return false;
        }
        plugin.deny(player, flag);
        return true;
    }

    // ------------------------------------------------------------------ build / break

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (e instanceof BlockMultiPlaceEvent multi) {
            for (BlockState s : multi.getReplacedBlockStates()) {
                if (denied(e.getPlayer(), s.getLocation(), RegionFlag.BUILD)) {
                    e.setCancelled(true);
                    return;
                }
            }
            return;
        }
        if (denied(e.getPlayer(), e.getBlock().getLocation(), RegionFlag.BUILD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation(), RegionFlag.BREAK)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSign(SignChangeEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation(), RegionFlag.BUILD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation(), RegionFlag.BUILD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation(), RegionFlag.BREAK)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (e.getPlayer() != null && denied(e.getPlayer(), e.getEntity().getLocation(), RegionFlag.BUILD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingBreakByEntity(HangingBreakByEntityEvent e) {
        Player p = player(e.getRemover());
        if (p != null) {
            if (denied(p, e.getEntity().getLocation(), RegionFlag.BREAK)) {
                e.setCancelled(true);
            }
        } else if (e.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION
                && !regions.allows(e.getEntity().getLocation(), RegionFlag.EXPLOSIONS, null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent e) {
        if (!(e instanceof HangingBreakByEntityEvent) && e.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION
                && !regions.allows(e.getEntity().getLocation(), RegionFlag.EXPLOSIONS, null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent e) {
        Player p = player(e.getAttacker());
        if (p != null && denied(p, e.getVehicle().getLocation(), RegionFlag.BREAK)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ interact / containers

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Block block = e.getClickedBlock();
        if (block == null || e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY) {
            return;
        }
        Player p = e.getPlayer();
        if (plugin.isWand(e.getItem())) {
            return; // the wand selects, it never uses the block
        }
        if (e.getAction() == Action.PHYSICAL) {
            RegionFlag flag = block.getType() == Material.FARMLAND || block.getType() == Material.TURTLE_EGG
                    ? RegionFlag.BREAK : RegionFlag.INTERACT;
            if (!regions.allows(block.getLocation(), flag, p)) {
                e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Material type = block.getType();
        BlockState state = block.getState(false);
        RegionFlag flag = null;
        if (state instanceof InventoryHolder || type == Material.JUKEBOX || type == Material.LECTERN) {
            flag = RegionFlag.CONTAINERS;
        } else if (interactBlocks.contains(type)) {
            flag = RegionFlag.INTERACT;
        }
        if (flag != null && !(p.isSneaking() && e.getItem() != null) && denied(p, block.getLocation(), flag)) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            e.setCancelled(true);
            return;
        }
        ItemStack item = e.getItem();
        if (item != null && buildItems.contains(item.getType())) {
            Location target = block.getRelative(e.getBlockFace()).getLocation();
            if (denied(p, block.getLocation(), RegionFlag.BUILD) || (!target.equals(block.getLocation())
                    && !regions.allows(target, RegionFlag.BUILD, p))) {
                e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onStationUse(StationUseEvent e) {
        if (denied(e.player(), e.block().getLocation(), RegionFlag.CONTAINERS)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity target = e.getRightClicked();
        if (target instanceof Player) {
            return;
        }
        RegionFlag flag = target instanceof InventoryHolder && target instanceof Vehicle ? RegionFlag.CONTAINERS
                : target instanceof Hanging || target instanceof ArmorStand ? RegionFlag.BUILD : RegionFlag.INTERACT;
        if (denied(e.getPlayer(), target.getLocation(), flag)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (denied(e.getPlayer(), e.getRightClicked().getLocation(), RegionFlag.BUILD)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ PvP, damage, hunger

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        Player attacker = player(e.getDamager());
        Entity victim = e.getEntity();
        if (victim instanceof Player target) {
            if (attacker != null && attacker != target
                    && (!regions.allows(target.getLocation(), RegionFlag.PVP, null)
                    || !regions.allows(attacker.getLocation(), RegionFlag.PVP, null))) {
                plugin.deny(attacker, RegionFlag.PVP);
                e.setCancelled(true);
            }
            return;
        }
        if (attacker == null) {
            if ((e.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || e.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION)
                    && (victim instanceof Hanging || victim instanceof ArmorStand)
                    && !regions.allows(victim.getLocation(), RegionFlag.EXPLOSIONS, null)) {
                e.setCancelled(true);
            }
            return;
        }
        RegionFlag flag = victim instanceof Hanging || victim instanceof ArmorStand || victim instanceof Vehicle
                ? RegionFlag.BREAK
                : victim instanceof Animals || victim instanceof AbstractVillager || victim instanceof Golem
                ? RegionFlag.INTERACT : null;
        if (flag != null && !(victim instanceof Enemy) && denied(attacker, victim.getLocation(), flag)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getCause() == EntityDamageEvent.DamageCause.VOID
                || e.getCause() == EntityDamageEvent.DamageCause.KILL) {
            return;
        }
        if (!regions.allows(p.getLocation(), RegionFlag.DAMAGE, null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && e.getFoodLevel() < p.getFoodLevel()
                && !regions.allows(p.getLocation(), RegionFlag.HUNGER, null)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ world flags

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!NATURAL.contains(e.getSpawnReason())) {
            return;
        }
        Location loc = e.getLocation();
        if (!regions.allows(loc, RegionFlag.MOB_SPAWNING, null)
                || (e.getEntity() instanceof Enemy && !regions.allows(loc, RegionFlag.HOSTILE_MOBS, null))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> !regions.allows(b.getLocation(), RegionFlag.EXPLOSIONS, null));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> !regions.allows(b.getLocation(), RegionFlag.EXPLOSIONS, null));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        Player p = e.getPlayer();
        if (p != null && plugin.nexus().permissions().has(p, "nexusworld.bypass")) {
            return;
        }
        if (!regions.allows(e.getBlock().getLocation(), RegionFlag.FIRE, null)) {
            if (p != null) {
                plugin.deny(p, RegionFlag.FIRE);
            }
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (!regions.allows(e.getBlock().getLocation(), RegionFlag.FIRE, null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (e.getSource().getType() == Material.FIRE || e.getSource().getType() == Material.SOUL_FIRE) {
            if (!regions.allows(e.getBlock().getLocation(), RegionFlag.FIRE, null)) {
                e.setCancelled(true);
            }
        }
    }

    /** The player behind a hit: the player, their projectile, their potion cloud or their TNT. */
    static Player player(Entity e) {
        if (e instanceof Player p) {
            return p;
        }
        ProjectileSource source = null;
        if (e instanceof Projectile proj) {
            source = proj.getShooter();
        } else if (e instanceof AreaEffectCloud cloud) {
            source = cloud.getSource();
        } else if (e instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        if (e instanceof AbstractArrow && source == null) {
            return null;
        }
        return source instanceof Player p ? p : null;
    }
}
