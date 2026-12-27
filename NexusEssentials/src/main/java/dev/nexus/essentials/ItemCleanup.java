package dev.nexus.essentials;

import dev.nexus.core.message.Placeholders;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;

/** Removes dropped items on a timer, with warnings, leaving anything that looks valuable or belongs to a plugin. */
public final class ItemCleanup {

    /** A pickup delay of 32767 marks an item that can never be picked up: a shop or hologram display. */
    private static final int NEVER_PICKED_UP = 32767;

    private final NexusEssentials plugin;
    private final List<BukkitTask> tasks = new ArrayList<>();

    ItemCleanup(NexusEssentials plugin) {
        this.plugin = plugin;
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
        ItemMeta meta = stack.hasItemMeta() ? stack.getItemMeta() : null;
        return meta == null || !meta.hasDisplayName() && !meta.hasEnchants()
                && meta.getPersistentDataContainer().getKeys().isEmpty();
    }
}
