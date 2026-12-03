package dev.nexus.core.reward;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import dev.nexus.core.item.CustomItemService;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * A set of rewards shared by kits, daily rewards, quests and crates:
 * <pre>
 * items: [ { material: DIAMOND, amount: 3 }, { serialized: "..." } ]
 * money: 250                  # needs an economy
 * xp-levels: 5
 * xp: 100                     # experience points
 * commands: ["lp user {player} parent add vip"]     # run by the console
 * player-commands: ["spawn"]                        # run as the player
 * messages: ["<green>You got a reward!"]            # sent to the player
 * broadcast: ["<gold>{player} opened a legendary crate!"]
 * permissions: ["nexus.title.hunter"]               # given for good through LuckPerms (needs LuckPerms)
 * </pre>
 * Placeholders: {player}, {uuid} and any the caller adds.
 */
public record RewardBundle(List<ItemStack> items, double money, int xpLevels, int xpPoints, List<String> commands,
                           List<String> playerCommands, List<String> messages, List<String> broadcast,
                           List<String> permissions) {

    public static final RewardBundle EMPTY = new RewardBundle(List.of(), 0, 0, 0, List.of(), List.of(), List.of(), List.of(),
            List.of());

    /** What to do with items that don't fit. */
    public enum Overflow { DROP, FAIL }

    public static RewardBundle parse(ConfigurationSection s, Logger log) {
        if (s == null) {
            return EMPTY;
        }
        return new RewardBundle(
                List.copyOf(RewardItems.parseList(s, "items", log)),
                Math.max(0, s.getDouble("money", 0)),
                Math.max(0, s.getInt("xp-levels", 0)),
                Math.max(0, s.getInt("xp", 0)),
                List.copyOf(s.getStringList("commands")),
                List.copyOf(s.getStringList("player-commands")),
                List.copyOf(s.getStringList("messages")),
                List.copyOf(s.getStringList("broadcast")),
                List.copyOf(s.getStringList("permissions")));
    }

    public boolean isEmpty() {
        return items.isEmpty() && money <= 0 && xpLevels <= 0 && xpPoints <= 0 && commands.isEmpty()
                && playerCommands.isEmpty() && messages.isEmpty() && broadcast.isEmpty() && permissions.isEmpty();
    }

    /** True if every item fits into the player's inventory at once. */
    public boolean fits(Player player) {
        return InventoryUtil.fitsAll(player.getInventory(), resolved());
    }

    /** Copies of the items, for preview menus. */
    public List<ItemStack> itemCopies() {
        List<ItemStack> out = new ArrayList<>();
        items.forEach(i -> out.add(CustomItemService.resolve(i).clone()));
        return out;
    }

    /** The items with custom item references turned into the real items (when their plugin has them now). */
    private List<ItemStack> resolved() {
        List<ItemStack> out = new ArrayList<>(items.size());
        items.forEach(i -> out.add(CustomItemService.resolve(i)));
        return out;
    }

    /**
     * Gives everything. With {@link Overflow#FAIL} nothing is given when the items don't fit (returns false).
     * With {@link Overflow#DROP} items that don't fit are dropped at the player's feet. Must run on the main thread.
     */
    public boolean give(NexusAPI nexus, Player player, Overflow overflow, Placeholders extra) {
        if (overflow == Overflow.FAIL && !fits(player)) {
            return false;
        }
        for (ItemStack item : resolved()) {
            int left = InventoryUtil.give(player.getInventory(), item, item.getAmount());
            int max = item.getMaxStackSize();
            while (left > 0) {
                int n = Math.min(left, max);
                player.getWorld().dropItemNaturally(player.getLocation(), item.asQuantity(n));
                left -= n;
            }
        }
        if (money > 0) {
            if (nexus.economy().isAvailable()) {
                nexus.economy().deposit(player, money);
            } else {
                nexus.plugin().getLogger().warning("A reward of " + money + " money for " + player.getName()
                        + " was skipped: no economy plugin.");
            }
        }
        if (xpLevels > 0) {
            player.giveExpLevels(xpLevels);
        }
        if (xpPoints > 0) {
            player.giveExp(xpPoints);
        }
        Placeholders ph = Placeholders.create().add("player", player.getName()).add("uuid", player.getUniqueId());
        if (extra != null) {
            ph.addAll(extra);
        }
        for (String node : permissions) {
            if (!nexus.integrations().grantPermission(player.getUniqueId(), node)) {
                nexus.plugin().getLogger().warning("Permission reward \"" + node + "\" for " + player.getName()
                        + " was skipped: LuckPerms is not installed. Use a command reward for your permission plugin.");
            }
        }
        for (String cmd : commands) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), fill(cmd, player));
        }
        for (String cmd : playerCommands) {
            player.performCommand(fill(cmd, player));
        }
        for (String m : messages) {
            player.sendMessage(TextFormatter.parse(ph.applyBraces(m), ph.toResolvers()));
        }
        for (String m : broadcast) {
            var line = TextFormatter.parse(ph.applyBraces(m), ph.toResolvers());
            Bukkit.getOnlinePlayers().forEach(online -> online.sendMessage(line));
            Bukkit.getConsoleSender().sendMessage(line);
        }
        return true;
    }

    private static String fill(String command, Player player) {
        String c = command.startsWith("/") ? command.substring(1) : command;
        return c.replace("{player}", player.getName()).replace("<player>", player.getName())
                .replace("{uuid}", player.getUniqueId().toString());
    }

    /** Short human summary, e.g. "3 items, $250.00, 5 levels", using the formats given. */
    public String summary(NexusAPI nexus, String itemsWord, String levelsWord) {
        List<String> parts = new ArrayList<>();
        int count = 0;
        for (ItemStack i : items) {
            count += i.getAmount();
        }
        if (count > 0) {
            parts.add(count + " " + itemsWord);
        }
        if (money > 0) {
            parts.add(nexus.economy().format(money));
        }
        if (xpLevels > 0) {
            parts.add(xpLevels + " " + levelsWord);
        }
        return String.join(", ", parts);
    }
}
