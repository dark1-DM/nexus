package dev.nexus.core.progress;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.EnumSet;
import java.util.Set;

/**
 * Turns Bukkit events into {@link NexusProgressEvent}s. Runs at MONITOR and ignores cancelled events, so anything a
 * claim, region, spawn or combat plugin blocked never counts.
 */
public final class ProgressListener implements Listener {

    private final Plugin plugin;
    private final PlacedBlockTracker placed;
    private volatile Set<ProgressType> enabledTypes = EnumSet.allOf(ProgressType.class);

    public ProgressListener(Plugin plugin, PlacedBlockTracker placed) {
        this.plugin = plugin;
        this.placed = placed;
    }

    public void setEnabledTypes(Set<ProgressType> types) {
        this.enabledTypes = types.isEmpty() ? EnumSet.noneOf(ProgressType.class) : EnumSet.copyOf(types);
    }

    public PlacedBlockTracker placed() {
        return placed;
    }

    private void fire(Player player, ProgressType type, String key, int amount, Location location, boolean playerPlaced, Event source) {
        if (amount <= 0 || !enabledTypes.contains(type) || player == null) {
            return;
        }
        plugin.getServer().getPluginManager().callEvent(
                new NexusProgressEvent(player, type, key, amount, location, playerPlaced, source));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        placed.markPlaced(block);
        fire(event.getPlayer(), ProgressType.BLOCK_PLACE, block.getType().name(), 1, block.getLocation(), false, event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        boolean byPlayer = placed.consume(block);
        String key = block.getType().name();
        fire(event.getPlayer(), ProgressType.BLOCK_BREAK, key, 1, block.getLocation(), byPlayer, event);
        if (block.getBlockData() instanceof Ageable age && age.getAge() >= age.getMaximumAge()) {
            // A replanted crop counts again once it is fully grown: growth, not placement, made it harvestable.
            fire(event.getPlayer(), ProgressType.HARVEST, key, 1, block.getLocation(), false, event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity dead = event.getEntity();
        Player killer = dead.getKiller();
        if (killer == null || killer == dead) {
            return;
        }
        if (dead instanceof Player) {
            fire(killer, ProgressType.PLAYER_KILL, "PLAYER", 1, dead.getLocation(), false, event);
        } else {
            fire(killer, ProgressType.MOB_KILL, dead.getType().name(), 1, dead.getLocation(), false, event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack result = event.getRecipe().getResult();
        int amount = result.getAmount();
        if (event.isShiftClick()) {
            // Shift-click crafts as many as the grid allows (bounded by inventory space; counted as the minimum stack).
            int min = Integer.MAX_VALUE;
            for (ItemStack ingredient : event.getInventory().getMatrix()) {
                if (ingredient != null && !ingredient.getType().isAir()) {
                    min = Math.min(min, ingredient.getAmount());
                }
            }
            amount = min == Integer.MAX_VALUE ? amount : amount * min;
            amount = Math.min(amount, freeSpace(player, result));
        }
        fire(player, ProgressType.CRAFT, result.getType().name(), amount, player.getLocation(), false, event);
    }

    private static int freeSpace(Player player, ItemStack item) {
        int space = 0;
        int max = item.getMaxStackSize();
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.getType().isAir()) {
                space += max;
            } else if (slot.isSimilar(item)) {
                space += Math.max(0, max - slot.getAmount());
            }
        }
        return space;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_FISH) {
            return;
        }
        Entity caught = event.getCaught();
        String key = caught instanceof Item item ? item.getItemStack().getType().name()
                : caught != null ? caught.getType().name() : "UNKNOWN";
        fire(event.getPlayer(), ProgressType.FISH, key, 1, event.getPlayer().getLocation(), false, event);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSmelt(FurnaceExtractEvent event) {
        Material type = event.getItemType();
        fire(event.getPlayer(), ProgressType.SMELT, type.name(), event.getItemAmount(), event.getBlock().getLocation(), false, event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent event) {
        fire(event.getEnchanter(), ProgressType.ENCHANT, event.getItem().getType().name(), event.getExpLevelCost(),
                event.getEnchantBlock().getLocation(), false, event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (event.getBreeder() instanceof Player player) {
            fire(player, ProgressType.BREED, event.getEntity().getType().name(), 1, event.getEntity().getLocation(), false, event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player) {
            fire(player, ProgressType.TAME, event.getEntity().getType().name(), 1, event.getEntity().getLocation(), false, event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        fire(event.getPlayer(), ProgressType.CONSUME, event.getItem().getType().name(), 1, event.getPlayer().getLocation(), false, event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (event.getEntity() instanceof Player victim) {
            Entity attacker = damager instanceof Projectile proj && proj.getShooter() instanceof Entity shooter
                    ? shooter : damager;
            int taken = (int) Math.round(event.getFinalDamage());
            if (attacker != victim && taken > 0) {
                fire(victim, ProgressType.DAMAGE_TAKEN, attacker.getType().name(), taken, victim.getLocation(), false, event);
            }
        }
        Player player = null;
        boolean projectile = false;
        if (damager instanceof Player p) {
            player = p;
        } else if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            player = p;
            projectile = true;
        }
        if (player == null || event.getEntity() == player) {
            return;
        }
        String key = event.getEntity().getType().name();
        int damage = (int) Math.round(event.getFinalDamage());
        fire(player, ProgressType.DAMAGE_DEALT, key, damage, event.getEntity().getLocation(), false, event);
        if (projectile) {
            fire(player, ProgressType.PROJECTILE_HIT, key, 1, event.getEntity().getLocation(), false, event);
        }
    }
}
