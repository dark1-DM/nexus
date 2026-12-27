package dev.nexus.essentials;

import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Container;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;

/**
 * Removes dropped items on a timer, with warnings, leaving death drops, containers with contents and anything that
 * looks valuable or belongs to a plugin.
 */
public final class ItemCleanup implements Listener {

    /** A pickup delay of 32767 marks an item that can never be picked up: a shop or hologram display. */
    private static final int NEVER_PICKED_UP = 32767;

    /** How far from the player, in blocks, a fresh item still counts as part of their death drops. */
    private static final double DEATH_DROP_RADIUS = 4;

    private final NexusEssentials plugin;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final NamespacedKey deathDrop;

    ItemCleanup(NexusEssentials plugin) {
        this.plugin = plugin;
        this.deathDrop = new NamespacedKey(plugin, "death-drop");
    }

    /**
     * Death drops are marked so the cleanup leaves them to the server's own despawn time. They only exist once the
     * event is over, so they are looked for on the next tick.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        if (event.getDrops().isEmpty()) {
            return;
        }
        Location at = event.getEntity().getLocation();
        plugin.getServer().getScheduler().runTask(plugin, () -> at.getWorld()
                .getNearbyEntities(at, DEATH_DROP_RADIUS, DEATH_DROP_RADIUS, DEATH_DROP_RADIUS,
                        entity -> entity instanceof Item && entity.getTicksLived() <= 2)
                .forEach(entity -> mark((Item) entity)));
    }

    /** A marked stack that merges into another takes its protection with it. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMerge(ItemMergeEvent event) {
        if (event.getEntity().getPersistentDataContainer().has(deathDrop)) {
            mark(event.getTarget());
        }
    }

    private void mark(Item item) {
        item.getPersistentDataContainer().set(deathDrop, PersistentDataType.BOOLEAN, true);
    }

    /** (Re)starts the timers from the config. */
    void start() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        long period = plugin.settingsFile().getInt("item-cleanup.interval-minutes", 15) * 60L * 20L;
        if (period <= 0) {
            return;
        }
        var scheduler = plugin.getServer().getScheduler();
        for (int seconds : new int[]{60, 10}) {
            tasks.add(scheduler.runTaskTimer(plugin, () -> warn(seconds), Math.max(1, period - seconds * 20L), period));
        }
        tasks.add(scheduler.runTaskTimer(plugin, () -> {
            int removed = clean();
            if (removed > 0) {
                plugin.getServer().getOnlinePlayers().forEach(p ->
                        plugin.messages().send(p, "cleanup.done", Placeholders.of("count", removed)));
            }
        }, period, period));
    }

    private void warn(int seconds) {
        plugin.getServer().getOnlinePlayers().forEach(p ->
                plugin.messages().send(p, "cleanup.warning", Placeholders.of("seconds", seconds)));
    }

    /** Removes the removable items in every world now; returns how many. */
    public int clean() {
        int minAge = plugin.settingsFile().getInt("item-cleanup.min-age-seconds", 120) * 20;
        int removed = 0;
        for (World world : plugin.getServer().getWorlds()) {
            for (Item item : world.getEntitiesByClass(Item.class)) {
                if (item.getTicksLived() >= minAge && removable(item) && !item.isUnlimitedLifetime()) {
                    item.remove();
                    removed++;
                }
            }
        }
        return removed;
    }

    static boolean removable(Item item) {
        if (item.getPickupDelay() >= NEVER_PICKED_UP || item.isInvulnerable()
                || item.customName() != null || !item.getPersistentDataContainer().getKeys().isEmpty()) {
            return false;
        }
        ItemStack stack = item.getItemStack();
        // Shulker boxes are kept even when empty: they are never litter.
        if (stack.getType().name().endsWith("SHULKER_BOX")) {
            return false;
        }
        ItemMeta meta = stack.hasItemMeta() ? stack.getItemMeta() : null;
        return meta == null || !meta.hasDisplayName() && !meta.hasEnchants()
                && meta.getPersistentDataContainer().getKeys().isEmpty() && !holdsSomething(meta);
    }

    /** Stored enchantments of a book, or items inside a bundle or a container block. */
    private static boolean holdsSomething(ItemMeta meta) {
        if (meta instanceof EnchantmentStorageMeta book && book.hasStoredEnchants()) {
            return true;
        }
        if (meta instanceof BundleMeta bundle && bundle.hasItems()) {
            return true;
        }
        return meta instanceof BlockStateMeta block && block.hasBlockState()
                && block.getBlockState() instanceof Container container && !container.getSnapshotInventory().isEmpty();
    }
}
