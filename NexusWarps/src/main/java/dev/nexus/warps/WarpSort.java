package dev.nexus.warps;

import java.util.Comparator;
import java.util.Locale;

/** Sort orders of the warps menu. */
public enum WarpSort {
    NAME(Comparator.comparing(Warp::key)),
    VISITS(Comparator.comparingLong(Warp::visits).reversed().thenComparing(Warp::key)),
    NEWEST(Comparator.comparingLong(Warp::createdAt).reversed().thenComparing(Warp::key)),
    /** Best average rating first (Stage 5); unrated warps last. */
    RATING(Comparator.comparingDouble((Warp w) -> {
        WarpRatings r = WarpRatings.current();
        return r == null ? 0 : -r.score(w.key()).average();
    }).thenComparing(Warp::key));

    private final Comparator<Warp> comparator;

    WarpSort(Comparator<Warp> comparator) {
        this.comparator = comparator;
    }

    public Comparator<Warp> comparator() {
        return comparator;
    }

    public WarpSort next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static WarpSort parse(String s, WarpSort def) {
        if (s == null) {
            return def;
        }
        for (WarpSort v : values()) {
            if (v.id().equalsIgnoreCase(s)) {
                return v;
            }
        }
        return def;
    }
}
