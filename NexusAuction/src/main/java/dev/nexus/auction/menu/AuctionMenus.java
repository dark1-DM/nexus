package dev.nexus.auction.menu;

import dev.nexus.auction.Listing;
import dev.nexus.auction.NexusAuction;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Shared helpers for the auction menus. */
public final class AuctionMenus {

    private AuctionMenus() {
    }

    /** Redraws every open auction menu (after a listing changed). */
    public static void refreshAll(NexusAuction plugin) {
        dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m.owner() == plugin);
    }

    /** The listed item itself with the template's lore sections appended. */
    public static ItemStack display(MenuTemplate template, Listing listing, Placeholders ph, String... loreSections) {
        List<String> lines = new ArrayList<>();
        for (String section : loreSections) {
            lines.addAll(template.section().getStringList(section));
        }
        return ItemBuilder.from(listing.itemCopy()).addLore(lines, ph).build();
    }
}
