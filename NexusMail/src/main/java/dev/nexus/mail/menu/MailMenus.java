package dev.nexus.mail.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mail.MailResult;
import dev.nexus.mail.NexusMail;
import dev.nexus.menus.Menu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Entry points for the mail menus and helpers they share. */
public final class MailMenus {

    private MailMenus() {
    }

    public static void openInbox(NexusMail plugin, Player player) {
        new InboxMenu(plugin).open(player);
    }

    /** Opens the compose menu; {@code parent} is where "back" leads (may be null). */
    public static void openCompose(NexusMail plugin, Player player, Menu parent) {
        ComposeMenu menu = new ComposeMenu(plugin);
        if (parent != null) {
            menu.parent(parent);
        }
        menu.open(player);
    }

    public static void openBlocks(NexusMail plugin, Player player) {
        new BlocksMenu(plugin).open(player);
    }

    static ItemStack head(ItemStack base, UUID player) {
        return ItemBuilder.from(base).skullOwner(Bukkit.getOfflinePlayer(player)).build();
    }

    static void onMain(NexusMail plugin, Runnable task) {
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    /** Reports a result when it arrives and then runs {@code after} (always on the main thread). */
    static void reportLater(NexusMail plugin, Player player, CompletableFuture<MailResult> future, Consumer<MailResult> after) {
        future.thenAccept(result -> onMain(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            if (!result.success()) {
                plugin.messages().send(player, result.messageKey(),
                        Placeholders.of("max", plugin.mail().settings().maxMessageLength()));
            }
            plugin.nexus().sounds().play(player, result.success() ? "success" : "error");
            if (after != null) {
                after.accept(result);
            }
        }));
    }

    /** Closes the menu, asks for one line of chat text and hands it to {@code then}. */
    static void prompt(NexusMail plugin, Player player, String key, String fallback, Consumer<String> then) {
        player.closeInventory();
        String prompt = plugin.messages().text(key, fallback, player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (input.isEmpty() || !player.isOnline()) {
                return;
            }
            then.accept(input.get());
        });
    }

    /** Splits text into lines of about {@code width} characters at spaces. */
    static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                while (word.length() > width) {
                    if (line.length() > 0) {
                        lines.add(line.toString());
                        line.setLength(0);
                    }
                    lines.add(word.substring(0, width));
                    word = word.substring(width);
                }
                if (line.length() + word.length() + (line.length() > 0 ? 1 : 0) > width) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                if (line.length() > 0) {
                    line.append(' ');
                }
                line.append(word);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /** Adds the text as lore lines (escaped: player text is never read as MiniMessage). */
    static ItemBuilder addText(ItemBuilder builder, String text, String lineTemplate, int width, int maxLines) {
        List<String> lines = wrap(text, width);
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            builder.addLore(List.of(lineTemplate), Placeholders.of("line", lines.get(i)));
        }
        if (lines.size() > maxLines) {
            builder.addLore(List.of(lineTemplate), Placeholders.of("line", "…"));
        }
        return builder;
    }
}
