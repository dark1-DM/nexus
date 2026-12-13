package dev.nexus.leaderboards;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.player.PlayerRecord;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The rankings that ship with the plugin. Guild levels live in {@link GuildMetric} so NexusGuilds stays optional. */
final class BuiltinMetrics {

    /** Records handled per tick while balances are read (the economy plugin is asked on the main thread). */
    private static final int BALANCE_BATCH = 150;

    private BuiltinMetrics() {
    }

    static List<Metric> create(Plugin plugin, NexusAPI nexus, StatStore stats, int kdrMinGames) {
        List<Metric> out = new ArrayList<>();
        out.add(new Metric("kills", plugin, "Kills", Material.DIAMOND_SWORD, Format.NUMBER, limit -> stats.top("kills", limit, 0)));
        out.add(new Metric("deaths", plugin, "Deaths", Material.SKELETON_SKULL, Format.NUMBER, limit -> stats.top("deaths", limit, 0)));
        out.add(new Metric("killstreak", plugin, "Best killstreak", Material.BLAZE_POWDER, Format.NUMBER, limit -> stats.top("streak", limit, 0)));
        out.add(new Metric("kdr", plugin, "Kill/death ratio", Material.IRON_SWORD, Format.RATIO, limit -> stats.top("kdr", limit, kdrMinGames)));
        out.add(new Metric("playtime", plugin, "Playtime", Material.CLOCK, Format.DURATION, limit -> playtime(nexus, limit)));
        out.add(new Metric("balance", plugin, "Balance", Material.GOLD_INGOT, Format.MONEY, limit -> balances(plugin, nexus, limit)));
        out.add(new Metric("auctionsales", plugin, "Auction sales", Material.EMERALD, Format.NUMBER,
                limit -> auction(nexus.database(), "COUNT(*)", limit)));
        out.add(new Metric("auctionearned", plugin, "Auction earnings", Material.GOLD_BLOCK, Format.MONEY,
                limit -> auction(nexus.database(), "SUM(price)", limit)));
        return out;
    }

    static CompletableFuture<List<Entry>> playtime(NexusAPI nexus, int limit) {
        return nexus.players().allRecords().thenApply(records -> records.stream()
                .filter(r -> r.playtimeSeconds() > 0)
                .map(r -> new Entry(r.uuid(), r.name(), r.playtimeSeconds()))
                .sorted(order()).limit(limit).toList());
    }

    static CompletableFuture<List<Entry>> balances(Plugin plugin, NexusAPI nexus, int limit) {
        CompletableFuture<List<Entry>> done = new CompletableFuture<>();
        if (!nexus.economy().isAvailable()) {
            done.complete(List.of());
            return done;
        }
        nexus.players().allRecords().whenComplete((records, error) -> {
            if (error != null) {
                done.completeExceptionally(error);
                return;
            }
            // the economy provider may only be touched on the main thread, so it is read a few players per tick
            plugin.getServer().getScheduler().runTask(plugin, () -> new BalanceRun(plugin, nexus, records, limit, done).start());
        });
        return done;
    }

    private static final class BalanceRun implements Runnable {
        private final Plugin plugin;
        private final NexusAPI nexus;
        private final List<PlayerRecord> records;
        private final int limit;
        private final CompletableFuture<List<Entry>> done;
        private final List<Entry> found = new ArrayList<>();
        private int next;

        BalanceRun(Plugin plugin, NexusAPI nexus, List<PlayerRecord> records, int limit, CompletableFuture<List<Entry>> done) {
            this.plugin = plugin;
            this.nexus = nexus;
            this.records = records;
            this.limit = limit;
            this.done = done;
        }

        void start() {
            run();
        }

        @Override
        public void run() {
            try {
                int end = Math.min(records.size(), next + BALANCE_BATCH);
                for (; next < end; next++) {
                    PlayerRecord r = records.get(next);
                    OfflinePlayer p = plugin.getServer().getOfflinePlayer(r.uuid());
                    double balance = nexus.economy().getBalance(p);
                    if (balance > 0) {
                        found.add(new Entry(r.uuid(), r.name(), balance));
                    }
                }
                if (next < records.size()) {
                    plugin.getServer().getScheduler().runTask(plugin, this);
                } else {
                    done.complete(found.stream().sorted(order()).limit(limit).toList());
                }
            } catch (RuntimeException e) {
                done.completeExceptionally(e);
            }
        }
    }

    /** Sold listings per seller. A server without NexusAuction has no table, which gives an empty ranking. */
    static CompletableFuture<List<Entry>> auction(DatabaseService db, String aggregate, int limit) {
        String table = db.table("auction_listings");
        String sql = "SELECT seller, MAX(seller_name), " + aggregate + " AS total FROM " + table
                + " WHERE status = 'SOLD' GROUP BY seller ORDER BY total DESC LIMIT " + Math.max(1, Math.min(limit, 1000));
        return db.transactionAsync(c -> {
            List<Entry> out = new ArrayList<>();
            // a missing table is an ordinary case here, so the error is answered with an empty list instead of being logged
            try (var st = c.prepareStatement(sql); var rs = st.executeQuery()) {
                while (rs.next()) {
                    out.add(new Entry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getDouble(3)));
                }
            } catch (java.sql.SQLException e) {
                return List.<Entry>of();
            }
            return out;
        });
    }

    static Comparator<Entry> order() {
        return Comparator.comparingDouble(Entry::value).reversed().thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER);
    }
}
