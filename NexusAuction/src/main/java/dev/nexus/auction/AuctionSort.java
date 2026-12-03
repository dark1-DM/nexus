package dev.nexus.auction;

import java.util.Comparator;
import java.util.Locale;

/** Sort orders of the auction browser. */
public enum AuctionSort {
    NEWEST(Comparator.comparingLong(Listing::createdAt).reversed()),
    CHEAPEST(Comparator.comparingDouble(Listing::price).thenComparing(Comparator.comparingLong(Listing::createdAt).reversed())),
    PRICIEST(Comparator.comparingDouble(Listing::price).reversed().thenComparing(Comparator.comparingLong(Listing::createdAt).reversed())),
    ENDING(Comparator.comparingLong(Listing::expiresAt));

    private final Comparator<Listing> comparator;

    AuctionSort(Comparator<Listing> comparator) {
        this.comparator = comparator;
    }

    public Comparator<Listing> comparator() {
        return comparator;
    }

    public AuctionSort next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static AuctionSort parse(String s, AuctionSort def) {
        for (AuctionSort v : values()) {
            if (v.id().equalsIgnoreCase(s)) {
                return v;
            }
        }
        return def;
    }
}
