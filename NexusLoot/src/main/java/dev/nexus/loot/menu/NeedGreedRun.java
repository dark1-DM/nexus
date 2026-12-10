package dev.nexus.loot.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.loot.LootService;
import dev.nexus.loot.distribution.NeedGreed;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.UUID;

/** Runs need/greed votes for a list of items, one item at a time. */
public final class NeedGreedRun {

    private final LootService loot;
    private final Plugin plugin;
    private final Queue<ItemStack> items;
    private final List<Player> players;
    private final Random random;
    private NeedGreed current;
    private ItemStack currentItem;
    private BukkitTask timeout;

    public NeedGreedRun(LootService loot, Plugin plugin, List<ItemStack> items, List<Player> players, Random random) {
        this.loot = loot;
        this.plugin = plugin;
        this.items = new ArrayDeque<>(items.stream().map(ItemStack::clone).toList());
        this.players = List.copyOf(players);
        this.random = random;
    }

    public void start() {
        next();
    }

    private void next() {
        currentItem = items.poll();
        if (currentItem == null) {
            current = null;
            return;
        }
        List<UUID> online = players.stream().filter(Player::isOnline).map(Player::getUniqueId).toList();
        if (online.isEmpty()) {
            return;
        }
        current = new NeedGreed(online);
        for (Player p : players) {
            if (p.isOnline()) {
                new NeedGreedMenu(plugin, this).open(p);
            }
        }
        timeout = Bukkit.getScheduler().runTaskLater(plugin, this::resolve, Math.max(20L, loot.settings().needGreedSeconds() * 20L));
    }

    public ItemStack item() {
        return currentItem == null ? null : currentItem.clone();
    }

    public NeedGreed vote() {
        return current;
    }

    /** A player's choice. Resolves at once when everyone voted. */
    public boolean vote(Player player, NeedGreed.Choice choice) {
        NeedGreed v = current;
        if (v == null || !v.vote(player.getUniqueId(), choice)) {
            return false;
        }
        if (v.complete()) {
            resolve();
        }
        return true;
    }

    private synchronized void resolve() {
        NeedGreed v = current;
        if (v == null) {
            return;
        }
        current = null;
        if (timeout != null) {
            timeout.cancel();
        }
        ItemStack item = currentItem;
        var outcome = v.resolve(random);
        for (Player p : players) {
            if (p.isOnline() && Holders.of(p) instanceof NeedGreedMenu m && m.run() == this) {
                p.closeInventory();
            }
        }
        if (outcome.isPresent()) {
            Player winner = Bukkit.getPlayer(outcome.get().winner());
            if (winner != null) {
                loot.giveItem(winner, item);
                for (Player p : players) {
                    if (p.isOnline()) {
                        ((dev.nexus.loot.NexusLoot) plugin).messages().send(p, "needgreed.won", Placeholders.create()
                                .add("player", winner.getName()).add("item", item.getType().name().toLowerCase().replace('_', ' '))
                                .add("choice", outcome.get().choice().name().toLowerCase()).add("roll", outcome.get().roll()));
                    }
                }
            } else {
                loot.giveItem(players.stream().filter(Player::isOnline).findFirst().orElse(null), item);
            }
        } else {
            // everyone passed: the item goes to a random online participant so nothing is lost
            List<Player> online = players.stream().filter(Player::isOnline).toList();
            if (!online.isEmpty()) {
                Player lucky = online.get(random.nextInt(online.size()));
                loot.giveItem(lucky, item);
                ((dev.nexus.loot.NexusLoot) plugin).messages().send(lucky, "needgreed.all-passed", Placeholders.create()
                        .add("item", item.getType().name().toLowerCase().replace('_', ' ')));
            }
        }
        Bukkit.getScheduler().runTaskLater(plugin, this::next, 10L);
    }
}
