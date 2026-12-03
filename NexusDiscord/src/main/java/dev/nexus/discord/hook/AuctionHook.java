package dev.nexus.discord.hook;

import dev.nexus.auction.Listing;
import dev.nexus.auction.event.AuctionListedEvent;
import dev.nexus.auction.event.AuctionSoldEvent;
import dev.nexus.discord.Formats;
import dev.nexus.discord.NexusDiscord;
import dev.nexus.discord.Text;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** NexusAuction listings and sales. Only loaded when NexusAuction is enabled. */
public final class AuctionHook implements Listener {

    private final NexusDiscord plugin;

    public AuctionHook(NexusDiscord plugin) {
        this.plugin = plugin;
    }

    private Formats.Values values(Listing l) {
        return plugin.discord().base()
                .put("seller", l.sellerName()).raw("seller_avatar", plugin.discord().avatar(l.seller(), l.sellerName()))
                .put("buyer", l.buyerName() == null ? "" : l.buyerName())
                .raw("buyer_avatar", l.buyer() == null ? "" : plugin.discord().avatar(l.buyer(), l.buyerName()))
                .put("item", Text.item(l.item())).raw("amount", l.item().getAmount())
                .put("price", plugin.nexus().economy().format(l.price())).raw("id", l.id());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onListed(AuctionListedEvent event) {
        Listing l = event.getListing();
        if (l.price() >= plugin.settingsFile().getDouble("events.auction-listed.min-price", 0)) {
            plugin.discord().post("auction-listed", values(l));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSold(AuctionSoldEvent event) {
        Listing l = event.getListing();
        if (l.price() >= plugin.settingsFile().getDouble("events.auction-sold.min-price", 0)) {
            plugin.discord().post("auction-sold", values(l));
        }
    }
}
