package dev.nexus.menus;

import dev.nexus.core.api.Nexus;
import org.bukkit.entity.Player;

/**
 * The search button of searchable lists (homes, warps, shop, auction, regions...). A click asks for the search text
 * (chat, or a text form on Bedrock) and reopens the list filtered; a right-click (Java) or a tap (Bedrock) clears it.
 * Menus opt in with {@link PaginatedMenu#searchable()} and filter with {@link PaginatedMenu#matches}.
 */
public final class SearchWidget {

    private SearchWidget() {
    }

    static void click(PaginatedMenu menu, MenuClick click) {
        Player player = click.player();
        // Bedrock has no right click, so there a tap clears an active search and the next tap searches again
        if (menu.search() != null && (click.isRight() || Nexus.isAvailable() && Nexus.api().integrations().isBedrock(player.getUniqueId()))) {
            menu.search(null);
            menu.refresh();
            return;
        }
        if (!Nexus.isAvailable()) {
            return;
        }
        player.closeInventory();
        String prompt = GuiContext.messages() == null ? "<gray>Type what to search for:"
                : prompt();
        Nexus.api().chatInput().request(player, prompt).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            input.ifPresent(menu::search);
            menu.open(player);
        });
    }

    private static String prompt() {
        NexusMenus menus = NexusMenus.get();
        dev.nexus.core.message.MessageBundle own = menus == null ? null
                : Nexus.api().messages().find(menus, "messages.yml");
        if (own != null) {
            return own.text("search.prompt", "<gray>Type what to search for (or cancel):", null);
        }
        return "<gray>Type what to search for (or cancel):";
    }
}
