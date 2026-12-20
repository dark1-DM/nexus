package dev.nexus.core.economy;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.database.Migration;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slots a player has bought for one feature ("homes", "warps"): the price of each purchase comes from a price list, the
 * count is kept per player in the shared database.
 * <p>
 * A purchase is one {@link MoneyJournal} entry: the counter goes up in the same transaction that records the intent, then the
 * money moves, and a crash in between is settled by recovery (the counter goes back down when the money never moved). A slot
 * is therefore never paid for twice and never given for free.
 *
 * @since API 11
 */
public final class SlotPurchases {

    public enum Result { BOUGHT, MAX_REACHED, NOT_ENOUGH_MONEY, ECONOMY_UNAVAILABLE, NOT_LOADED, ERROR }

    /** Price of every purchase in order; the list length is also the most slots one player can buy. */
    public record Prices(List<Double> list) {
        public Prices {
            list = List.copyOf(list);
        }

        public static Prices of(List<?> raw) {
            java.util.ArrayList<Double> out = new java.util.ArrayList<>();
            for (Object o : raw) {
                if (o instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() >= 0) {
                    out.add(Math.round(n.doubleValue() * 100.0) / 100.0);
                }
            }
            return new Prices(out);
        }

        public int max() {
            return list.size();
        }

        /** Price of the purchase that follows {@code bought} earlier ones, or -1 when nothing is left to buy. */
        public double next(int bought) {
            return bought < 0 || bought >= list.size() ? -1 : list.get(bought);
        }
    }

    private final NexusAPI nexus;
    private final String kind;
    private final String scope;
    private final String table;
    private final Map<UUID, Integer> cache = new ConcurrentHashMap<>();

    public SlotPurchases(NexusAPI nexus, String kind) throws SQLException {
        this.nexus = nexus;
        this.kind = kind;
        this.scope = "slots-" + kind;
        this.table = nexus.database().table("slot_purchases");
        nexus.database().migrate("core-slot-purchases", List.of(Migration.of(1, "create slot purchases", nexus.database(), d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (owner CHAR(36) NOT NULL, kind VARCHAR(32) NOT NULL, "
                        + "bought INT NOT NULL, PRIMARY KEY (owner, kind))"))));
        nexus.journal().register(scope, "buy", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) {
                // the counter was raised together with the intent
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                UUID owner = UUID.fromString(e.data().split("\\|")[0]);
                try {
                    nexus.database().update("UPDATE " + table + " SET bought = bought - 1 WHERE owner = ? AND kind = ? AND bought > 0", owner, kind);
                } catch (SQLException ex) {
                    nexus.logger().warn("Could not undo a slot purchase of " + owner + ": " + ex.getMessage());
                }
                cache.remove(owner);
            }
        });
    }

    public void close() {
        nexus.journal().unregister(scope);
    }

    /** Reads the player's count into the cache. */
    public CompletableFuture<Integer> load(UUID owner) {
        return nexus.database().selectOneAsync("SELECT bought FROM " + table + " WHERE owner = ? AND kind = ?",
                rs -> rs.getInt(1), owner, kind).thenApply(o -> {
                    int n = o.orElse(0);
                    cache.put(owner, n);
                    return n;
                });
    }

    /** Slots the player has bought (0 until {@link #load} finished). */
    public int bought(UUID owner) {
        return cache.getOrDefault(owner, 0);
    }

    public boolean loaded(UUID owner) {
        return cache.containsKey(owner);
    }

    public void forget(UUID owner) {
        cache.remove(owner);
    }

    /** Sets the count (admin command). */
    public CompletableFuture<Void> set(UUID owner, int count) {
        int value = Math.max(0, count);
        String sql = nexus.database().type().upsert(table, List.of("owner", "kind"), List.of("owner", "kind", "bought"));
        return nexus.database().updateAsync(sql, owner, kind, value).thenAccept(n -> cache.put(owner, value));
    }

    /**
     * Buys the next slot for {@code owner}. Completes off the main thread; the cache is up to date when it does.
     *
     * @param price what the purchase costs (from {@link Prices#next}); -1 means nothing is left to buy
     */
    public CompletableFuture<Result> buy(org.bukkit.OfflinePlayer owner, double price, int max) {
        UUID id = owner.getUniqueId();
        if (!loaded(id)) {
            return CompletableFuture.completedFuture(Result.NOT_LOADED);
        }
        if (price < 0 || bought(id) >= max) {
            return CompletableFuture.completedFuture(Result.MAX_REACHED);
        }
        if (price > 0 && !nexus.economy().isAvailable()) {
            return CompletableFuture.completedFuture(Result.ECONOMY_UNAVAILABLE);
        }
        if (price > 0 && !nexus.economy().has(owner, price)) {
            return CompletableFuture.completedFuture(Result.NOT_ENOUGH_MONEY);
        }
        List<Leg> legs = price > 0 ? List.of(new Leg(id, -price)) : List.of();
        if (legs.isEmpty()) {
            return nexus.database().transactionAsync(c -> raise(c, id, max)).thenApply(ok -> finish(id, ok));
        }
        return nexus.journal().run(scope, "buy", id + "|" + kind, "slot purchase: " + kind, legs, c -> raise(c, id, max))
                .thenApply(out -> {
                    if (out.ok()) {
                        cache.merge(id, 1, Integer::sum);
                        return Result.BOUGHT;
                    }
                    return "refused".equals(out.error()) ? Result.MAX_REACHED
                            : out.error() != null && out.error().toLowerCase(java.util.Locale.ROOT).contains("insufficient")
                            ? Result.NOT_ENOUGH_MONEY : Result.ERROR;
                });
    }

    private Result finish(UUID id, boolean ok) {
        if (ok) {
            cache.merge(id, 1, Integer::sum);
            return Result.BOUGHT;
        }
        return Result.MAX_REACHED;
    }

    /** Raises the counter by one when it is below {@code max}. False when it is not. */
    private boolean raise(Connection c, UUID owner, int max) throws SQLException {
        try (PreparedStatement up = c.prepareStatement("UPDATE " + table + " SET bought = bought + 1 WHERE owner = ? AND kind = ? AND bought < ?")) {
            up.setString(1, owner.toString());
            up.setString(2, kind);
            up.setInt(3, max);
            if (up.executeUpdate() == 1) {
                return true;
            }
        }
        try (PreparedStatement q = c.prepareStatement("SELECT bought FROM " + table + " WHERE owner = ? AND kind = ?")) {
            q.setString(1, owner.toString());
            q.setString(2, kind);
            try (ResultSet rs = q.executeQuery()) {
                if (rs.next()) {
                    return false; // the row exists and is at the limit
                }
            }
        }
        if (max < 1) {
            return false;
        }
        try (PreparedStatement in = c.prepareStatement("INSERT INTO " + table + " (owner, kind, bought) VALUES (?, ?, 1)")) {
            in.setString(1, owner.toString());
            in.setString(2, kind);
            in.executeUpdate();
            return true;
        }
    }
}
