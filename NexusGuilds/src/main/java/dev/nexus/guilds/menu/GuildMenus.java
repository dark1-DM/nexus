package dev.nexus.guilds.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.guilds.GuildResult;
import dev.nexus.guilds.NexusGuilds;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Entry points for the guild menus and helpers they share. */
public final class GuildMenus {

    private GuildMenus() {
    }

    /** The guild menu when in a guild, the start menu otherwise. */
    public static void openMain(NexusGuilds plugin, Player player) {
        if (plugin.guilds().guildOf(player.getUniqueId()).isPresent()) {
            new GuildMenu(plugin).open(player);
        } else {
            new StartMenu(plugin).open(player);
        }
    }

    public static void openInvites(NexusGuilds plugin, Player player) {
        new InvitesMenu(plugin).open(player);
    }

    public static void openTop(NexusGuilds plugin, Player player) {
        new TopMenu(plugin).open(player);
    }

    public static void refreshAll(NexusGuilds plugin) {
        dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m.owner() == plugin);
    }

    static ItemStack head(ItemStack base, UUID player) {
        return ItemBuilder.from(base).skullOwner(Bukkit.getOfflinePlayer(player)).build();
    }

    static boolean report(NexusGuilds plugin, Player player, GuildResult result) {
        if (!result.success()) {
            plugin.messages().send(player, result.messageKey());
        }
        plugin.nexus().sounds().play(player, result.success() ? "success" : "error");
        return result.success();
    }

    /** Runs on the main thread: at once when already there, otherwise at the next tick. */
    static void onMain(NexusGuilds plugin, Runnable task) {
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    /** Reports the result of an asynchronous action on the main thread. */
    static void reportLater(NexusGuilds plugin, Player player, CompletableFuture<GuildResult> future, Runnable after) {
        future.thenAccept(result -> onMain(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            report(plugin, player, result);
            if (after != null) {
                after.run();
            }
        }));
    }

    /** Closes the menu, asks for a line of chat text and hands it to {@code then}; the menu is reopened by {@code then}. */
    static void prompt(NexusGuilds plugin, Player player, String key, String fallback, Consumer<String> then) {
        player.closeInventory();
        String prompt = plugin.messages().text(key, fallback, player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (input.isEmpty() || !player.isOnline()) {
                return;
            }
            then.accept(input.get());
        });
    }
}
