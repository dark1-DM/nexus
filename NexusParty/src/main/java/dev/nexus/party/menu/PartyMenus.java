package dev.nexus.party.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.party.NexusParty;
import dev.nexus.party.PartyResult;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/** Entry points for the party menus, and helpers they share. */
public final class PartyMenus {

    private PartyMenus() {
    }

    /** The party menu when in a party, the start menu otherwise. */
    public static void openMain(NexusParty plugin, Player player) {
        if (plugin.parties().partyOf(player.getUniqueId()).isPresent()) {
            new PartyMenu(plugin).open(player);
        } else {
            new StartMenu(plugin).open(player);
        }
    }

    public static void openInvites(NexusParty plugin, Player player) {
        new InvitesMenu(plugin).open(player);
    }

    /** Re-renders every open party menu (called after anything changed). */
    public static void refreshAll(NexusParty plugin) {
        dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m.owner() == plugin);
    }

    static ItemStack head(ItemStack base, UUID player) {
        return ItemBuilder.from(base).skullOwner(Bukkit.getOfflinePlayer(player)).build();
    }

    /** Sends the failure message of a result and plays the matching sound; returns success. */
    static boolean report(NexusParty plugin, Player player, PartyResult result) {
        if (!result.success()) {
            plugin.messages().send(player, result.messageKey());
        }
        plugin.nexus().sounds().play(player, result.success() ? "success" : "error");
        return result.success();
    }
}
