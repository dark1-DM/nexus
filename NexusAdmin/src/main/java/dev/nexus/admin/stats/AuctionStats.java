package dev.nexus.admin.stats;

import dev.nexus.auction.AuctionSort;
import dev.nexus.auction.NexusAuction;

import java.util.Map;

/** Active auction listings. */
public final class AuctionStats implements StatSource {

    private final NexusAuction auction;

    public AuctionStats(org.bukkit.plugin.Plugin plugin) {
        this.auction = (NexusAuction) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        out.put("auctions", String.valueOf(auction.auctions().active(AuctionSort.NEWEST, null).size()));
    }
}
