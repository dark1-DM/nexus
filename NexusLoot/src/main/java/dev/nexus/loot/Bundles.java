package dev.nexus.loot;

import dev.nexus.core.reward.RewardBundle;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Helpers for combining and scaling {@link RewardBundle}s. */
public final class Bundles {

    private Bundles() {
    }

    public static RewardBundle merge(List<RewardBundle> parts) {
        List<ItemStack> items = new ArrayList<>();
        double money = 0;
        int levels = 0;
        int points = 0;
        List<String> commands = new ArrayList<>();
        List<String> playerCommands = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        List<String> broadcast = new ArrayList<>();
        List<String> permissions = new ArrayList<>();
        for (RewardBundle b : parts) {
            b.items().forEach(i -> items.add(i.clone()));
            money += b.money();
            levels += b.xpLevels();
            points += b.xpPoints();
            commands.addAll(b.commands());
            playerCommands.addAll(b.playerCommands());
            messages.addAll(b.messages());
            broadcast.addAll(b.broadcast());
            permissions.addAll(b.permissions());
        }
        return new RewardBundle(items, money, levels, points, commands, playerCommands, messages, broadcast, permissions);
    }

    /** Item amounts and money multiplied by {@code factor}; commands and messages are repeated {@code factor} times only when {@code repeatCommands}. */
    public static RewardBundle scale(RewardBundle b, int factor) {
        if (factor == 1) {
            return b;
        }
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack i : b.items()) {
            ItemStack c = i.clone();
            c.setAmount(Math.max(1, Math.min(c.getMaxStackSize() * 36, c.getAmount() * factor)));
            items.add(c);
        }
        return new RewardBundle(items, b.money() * factor, b.xpLevels() * factor, b.xpPoints() * factor, b.commands(),
                b.playerCommands(), b.messages(), b.broadcast(), b.permissions());
    }

    /** One bundle per item, so items can be handed to different players. */
    public static List<RewardBundle> splitItems(RewardBundle b) {
        List<RewardBundle> out = new ArrayList<>();
        for (ItemStack i : b.items()) {
            out.add(new RewardBundle(List.of(i.clone()), 0, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of()));
        }
        return out;
    }

    /** The part of a bundle that is not items. */
    public static RewardBundle withoutItems(RewardBundle b) {
        return new RewardBundle(List.of(), b.money(), b.xpLevels(), b.xpPoints(), b.commands(), b.playerCommands(),
                b.messages(), b.broadcast(), b.permissions());
    }
}
