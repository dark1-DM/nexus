package dev.nexus.hub.menu;

import dev.nexus.core.api.Nexus;
import dev.nexus.hub.NexusHub;
import org.bukkit.entity.Player;

/** The search started from the main menu: ask for the text in chat, then show the matching plugins and panels. */
final class HubSearch {

    private HubSearch() {
    }

    static void ask(NexusHub plugin, Player player, HubMenu from) {
        player.closeInventory();
        String prompt = plugin.messages().text("search.prompt", "<gray>Type what to search for:", player);
        Nexus.api().chatInput().request(player, prompt).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            if (input.isEmpty()) {
                from.open(player);
                return;
            }
            ListMenu.searching(plugin, input.get()).parent(from).open(player);
        });
    }
}
