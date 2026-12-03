package dev.nexus.menus;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.Function;
import java.util.function.Predicate;

/** Chat prompts for editor menus: close the menu, ask in chat, handle the answer on the main thread, reopen the menu. */
public final class ChatPrompt {

    private ChatPrompt() {
    }

    /**
     * Asks with the message at {@code promptKey} of {@code messages}; runs {@code onText} on the main thread and reopens
     * {@code back} when it returns true (or when the player cancels or the prompt times out).
     */
    public static void ask(Plugin plugin, MessageBundle messages, Player player, String promptKey, Menu back, Predicate<String> onText) {
        player.closeInventory();
        String prompt = messages.text(promptKey, "Value?", player);
        Nexus.api().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            if (text.isEmpty() || onText.test(text.get())) {
                back.open(player);
            }
        }));
    }

    /** A prompt that saves one value: sends {@code editor.saved} or {@code editor.bad-value} and reopens {@code back}. */
    public static void askValue(Plugin plugin, MessageBundle messages, Player player, String promptKey, Menu back,
                                Function<String, Boolean> save) {
        ask(plugin, messages, player, promptKey, back, text -> {
            messages.send(player, Boolean.TRUE.equals(save.apply(text)) ? "editor.saved" : "editor.bad-value");
            return true;
        });
    }
}
