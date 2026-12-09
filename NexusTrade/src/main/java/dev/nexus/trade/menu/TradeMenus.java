package dev.nexus.trade.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeResult;
import dev.nexus.trade.TradeSession;
import dev.nexus.menus.NexusMenus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.function.Consumer;

/** Entry points for the trade menus and helpers they share. */
public final class TradeMenus {

    private TradeMenus() {
    }

    public static void openStart(NexusTrade plugin, Player player) {
        new StartMenu(plugin).open(player);
    }

    public static void openPicker(NexusTrade plugin, Player player) {
        new PickerMenu(plugin).open(player);
    }

    public static void openRequests(NexusTrade plugin, Player player) {
        new RequestsMenu(plugin).open(player);
    }

    public static void openHistory(NexusTrade plugin, Player player) {
        new HistoryMenu(plugin, player.getUniqueId(), player.getName()).open(player);
    }

    public static void open(Plugin plugin, TradeSession session, Player player) {
        new TradeMenu((NexusTrade) plugin, session, player.getUniqueId()).open(player);
    }

    /** Redraws the trade menus of one session. */
    public static void refresh(Plugin plugin, TradeSession session) {
        NexusMenus.service().refreshMenus(m -> m instanceof TradeMenu t && t.session() == session);
    }

    /** Redraws every NexusTrade menu (request lists change). */
    public static void refreshAll(Plugin plugin) {
        NexusMenus.service().refreshMenus(m -> m.owner() == plugin && !(m instanceof TradeMenu));
    }

    /** Closes the player's trade menu of this session, if it is open. */
    public static void closeFor(Player player, TradeSession session) {
        var top = player.getOpenInventory().getTopInventory();
        if (top != null && top.getHolder(false) instanceof TradeMenu menu && menu.session() == session) {
            player.closeInventory();
        }
    }

    static ItemStack head(ItemStack base, UUID player) {
        return ItemBuilder.from(base).skullOwner(Bukkit.getOfflinePlayer(player)).build();
    }

    static void onMain(NexusTrade plugin, Runnable task) {
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    static boolean report(NexusTrade plugin, Player player, TradeResult result) {
        if (!result.success()) {
            plugin.messages().send(player, result.messageKey(), Placeholders.of("max", plugin.trade().settings().maxItems()));
        }
        plugin.nexus().sounds().play(player, result.success() ? "click" : "error");
        return result.success();
    }

    /** Closes the menu, asks for one line of chat text and hands it to {@code then} (empty when cancelled). */
    static void prompt(NexusTrade plugin, Player player, String key, String fallback, Consumer<java.util.Optional<String>> then) {
        player.closeInventory();
        String prompt = plugin.messages().text(key, fallback, player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> onMain(plugin, () -> {
            if (player.isOnline()) {
                then.accept(input);
            }
        }));
    }
}
