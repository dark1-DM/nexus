package dev.nexus.crates.menu.editor;

import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.NexusCrates;
import dev.nexus.menus.Menu;
import org.bukkit.entity.Player;

import java.util.function.Function;

/** Shared bits of the crate editor menus. */
public final class EditorMenus {

    public static final String PERMISSION = "nexuscrates.admin.edit";

    private EditorMenus() {
    }

    /**
     * Closes the menu, asks for a value in chat (messages.yml {@code editor.prompt-<key>}), applies it and reopens
     * {@code back}. {@code apply} returns false when the value is invalid. Typing "cancel" changes nothing.
     */
    static void ask(NexusCrates plugin, Player player, String key, Function<String, Boolean> apply, Menu back) {
        player.closeInventory();
        String prompt = plugin.messages().text("editor.prompt-" + key, "Type a value:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (text.isPresent()) {
                if (apply.apply(text.get().trim())) {
                    plugin.messages().send(player, "editor.saved");
                    plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.win", "success"));
                } else {
                    plugin.messages().send(player, "editor.bad-value", Placeholders.of("value", text.get()));
                    plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.error", "error"));
                }
            }
            if (player.isOnline() && back != null) {
                back.open(player);
            }
        }));
    }

    static String yesNo(NexusCrates plugin, boolean value) {
        return plugin.messages().file().getString(value ? "editor.yes" : "editor.no", value ? "yes" : "no");
    }
}
