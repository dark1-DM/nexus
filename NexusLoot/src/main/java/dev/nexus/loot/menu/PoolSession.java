package dev.nexus.loot.menu;

import dev.nexus.loot.LootService;
import dev.nexus.loot.distribution.LootPool;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A shared pool opened for a group: first click takes an item; when time runs out the rest goes round robin. */
public final class PoolSession {

    private final LootService loot;
    private final Plugin plugin;
    private final LootPool pool;
    private final List<Player> players;
    private BukkitTask expiry;
    private boolean finished;

    public PoolSession(LootService loot, Plugin plugin, LootPool pool, List<Player> players) {
        this.loot = loot;
        this.plugin = plugin;
        this.pool = pool;
        this.players = new ArrayList<>(players);
    }

    public LootPool pool() {
        return pool;
    }

    public void open() {
        for (Player p : players) {
            new PoolMenu(plugin, loot, this).open(p);
        }
        long ticks = Math.max(20L, loot.settings().poolSeconds() * 20L);
        expiry = Bukkit.getScheduler().runTaskLater(plugin, this::finish, ticks);
    }

    /** Called by a menu click. Gives the item and refreshes everyone's menu. Returns false when it was already taken. */
    public boolean take(Player player, int index) {
        ItemStack item = pool.take(player.getUniqueId(), index, System.currentTimeMillis());
        if (item == null) {
            return false;
        }
        loot.giveItem(player, item);
        for (Player p : players) {
            if (p.isOnline() && Holders.of(p) instanceof PoolMenu m && m.session() == this) {
                m.refresh();
            }
        }
        if (pool.empty()) {
            finish();
        }
        return true;
    }

    /** Hands what is left to the online participants in turn and closes the menus. */
    public synchronized void finish() {
        if (finished) {
            return;
        }
        finished = true;
        if (expiry != null) {
            expiry.cancel();
        }
        List<Player> online = players.stream().filter(Player::isOnline).toList();
        List<ItemStack> left = pool.remaining();
        int i = 0;
        for (ItemStack item : left) {
            if (online.isEmpty()) {
                break;
            }
            Player p = online.get(i++ % online.size());
            pool.take(p.getUniqueId(), indexOf(item), 0L); // marks it taken (time 0 is before expiry)
            loot.giveItem(p, item);
        }
        for (Player p : players) {
            if (p.isOnline() && Holders.of(p) instanceof PoolMenu m && m.session() == this) {
                p.closeInventory();
            }
        }
    }

    private int indexOf(ItemStack item) {
        for (int i = 0; i < pool.size(); i++) {
            ItemStack peek = pool.peek(i);
            if (peek != null && peek.isSimilar(item) && peek.getAmount() == item.getAmount()) {
                return i;
            }
        }
        return -1;
    }

    public List<UUID> participantIds() {
        return players.stream().map(Player::getUniqueId).toList();
    }
}
