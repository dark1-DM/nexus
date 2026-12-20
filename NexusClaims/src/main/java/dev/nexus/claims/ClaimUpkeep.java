package dev.nexus.claims;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.database.Migration;
import dev.nexus.core.message.Placeholders;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * A daily charge for land. Each owner pays {@code cost-per-chunk-per-day} for every chunk beyond {@code free-chunks}, taken
 * from their balance once a day, online or not. A day that cannot be paid is added to the next one; when the unpaid days pass
 * {@code grace-days} the owner's claims are released (no refund), so abandoned land goes back to the wilderness.
 * <p>
 * The next due time is written before the money is taken, so a crash in between skips a day at worst and never charges it
 * twice. Claims of the server and of towns (no player owner) are not charged.
 */
public final class ClaimUpkeep {

    private static final long DAY = 86_400_000L;

    /** Settings from config.yml {@code upkeep}. */
    public record Settings(boolean enabled, double perChunkPerDay, int freeChunks, int graceDays) {
        static Settings read(ConfigFile c) {
            return new Settings(c.getBoolean("upkeep.enabled", false),
                    Math.max(0, c.getDouble("upkeep.cost-per-chunk-per-day", 0)),
                    Math.max(0, c.getInt("upkeep.free-chunks", 0)),
                    Math.max(0, c.getInt("upkeep.grace-days", 7)));
        }

        public boolean active() {
            return enabled && perChunkPerDay > 0;
        }
    }

    /** What the table keeps for one owner: when the next charge is due and how many days are unpaid. */
    public record State(long dueAt, int overdue) {
    }

    private final NexusClaims plugin;
    private final NexusAPI nexus;
    private final String table;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private volatile Settings settings = new Settings(false, 0, 0, 7);
    private long lastClock;

    ClaimUpkeep(NexusClaims plugin, NexusAPI nexus) throws SQLException {
        this.plugin = plugin;
        this.nexus = nexus;
        this.table = nexus.database().table("claims_upkeep");
        nexus.database().migrate("claims-upkeep", List.of(Migration.of(1, "claim upkeep", nexus.database(), d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (owner CHAR(36) NOT NULL PRIMARY KEY, due_at BIGINT NOT NULL, overdue INT NOT NULL)"))));
        nexus.database().select("SELECT owner, due_at, overdue FROM " + table, rs -> {
            states.put(UUID.fromString(rs.getString(1)), new State(rs.getLong(2), rs.getInt(3)));
            return null;
        });
    }

    void configure(ConfigFile config) {
        settings = Settings.read(config);
    }

    public Settings settings() {
        return settings;
    }

    /** Chunks of the owner that cost money. */
    public int billableChunks(UUID owner) {
        return Math.max(0, plugin.claims().chunkCount(owner) - settings.freeChunks());
    }

    /** What the owner pays per day for the land they hold now. */
    public double dailyCost(UUID owner) {
        return settings.active() ? billableChunks(owner) * settings.perChunkPerDay() : 0;
    }

    public int overdueDays(UUID owner) {
        State s = states.get(owner);
        return s == null ? 0 : s.overdue();
    }

    /** Milliseconds until the next charge, or -1 when the owner is not charged. */
    public long untilDue(UUID owner, long now) {
        State s = states.get(owner);
        return s == null || billableChunks(owner) == 0 ? -1 : Math.max(0, s.dueAt() - now);
    }

    /** Days the owner can still be behind before their claims are released. */
    public int daysLeft(UUID owner) {
        return Math.max(0, settings.graceDays() - overdueDays(owner));
    }

    /**
     * Charges everyone who is due. Main thread. Returns how many owners were charged or marked behind.
     */
    public int run(long now) {
        lastClock = now;
        Settings s = settings;
        if (!s.active() || !nexus.economy().isAvailable()) {
            return 0; // no economy (or it has not started yet): nobody is charged and nobody falls behind
        }
        Map<UUID, Boolean> seen = new HashMap<>();
        for (Claim c : plugin.claims().all()) {
            if (c.owner() != null && !c.isServerClaim() && isPlayer(c.owner())) {
                seen.put(c.owner(), Boolean.TRUE);
            }
        }
        int handled = 0;
        for (UUID owner : seen.keySet()) {
            if (billableChunks(owner) == 0) {
                forget(owner);
                continue;
            }
            State state = states.get(owner);
            if (state == null) {
                // First sight: the first charge comes a day from now.
                save(owner, new State(now + DAY, 0));
                continue;
            }
            if (now >= state.dueAt()) {
                charge(owner, state, now);
                handled++;
            }
        }
        // owners that no longer hold any claim
        for (UUID owner : List.copyOf(states.keySet())) {
            if (!seen.containsKey(owner)) {
                forget(owner);
            }
        }
        return handled;
    }

    /** Towns and other non-player owners hold claims under their own id; only real players pay. */
    private boolean isPlayer(UUID owner) {
        OfflinePlayer p = plugin.getServer().getOfflinePlayer(owner);
        return p.isOnline() || p.hasPlayedBefore();
    }

    private void charge(UUID owner, State state, long now) {
        Settings s = settings;
        double daily = billableChunks(owner) * s.perChunkPerDay();
        double owed = Math.round(daily * (state.overdue() + 1) * 100.0) / 100.0;
        save(owner, new State(now + DAY, state.overdue())); // before the money moves: a crash skips a day, never doubles one
        OfflinePlayer who = plugin.getServer().getOfflinePlayer(owner);
        Player online = who.getPlayer();
        Placeholders ph = Placeholders.create().add("cost", nexus.economy().format(owed)).add("daily", nexus.economy().format(daily))
                .add("chunks", billableChunks(owner)).add("days", state.overdue() + 1).add("grace", s.graceDays());
        if (nexus.economy().isAvailable() && nexus.economy().withdraw(who, owed).success()) {
            save(owner, new State(now + DAY, 0));
            if (online != null) {
                plugin.messages().send(online, "upkeep.paid", ph);
            }
            return;
        }
        int overdue = state.overdue() + 1;
        if (overdue > s.graceDays()) {
            int released = plugin.claims().deleteAllFor(owner);
            forget(owner);
            plugin.getLogger().info("Released " + released + " claim(s) of " + owner + ": upkeep unpaid for " + overdue + " days.");
            if (online != null) {
                plugin.messages().send(online, "upkeep.released", ph.add("claims", released));
            }
            return;
        }
        save(owner, new State(now + DAY, overdue));
        if (online != null) {
            plugin.messages().send(online, "upkeep.unpaid", ph.add("left", s.graceDays() - overdue));
        }
    }

    /** Tells a joining player that they are behind. */
    public void remind(Player player) {
        int overdue = overdueDays(player.getUniqueId());
        if (!settings.active() || overdue <= 0) {
            return;
        }
        double owed = Math.round(dailyCost(player.getUniqueId()) * (overdue + 1) * 100.0) / 100.0;
        plugin.messages().send(player, "upkeep.unpaid", Placeholders.create().add("cost", nexus.economy().format(owed))
                .add("days", overdue).add("left", daysLeft(player.getUniqueId())).add("grace", settings.graceDays()));
    }

    private void save(UUID owner, State state) {
        states.put(owner, state);
        String sql = nexus.database().type().upsert(table, List.of("owner"), List.of("owner", "due_at", "overdue"));
        nexus.database().updateAsync(sql, owner, state.dueAt(), state.overdue()).exceptionally(e -> {
            plugin.getLogger().log(Level.WARNING, "Could not save the upkeep state of " + owner, e);
            return null;
        });
    }

    private void forget(UUID owner) {
        if (states.remove(owner) != null) {
            nexus.database().updateAsync("DELETE FROM " + table + " WHERE owner = ?", owner);
        }
    }

    long lastRun() {
        return lastClock;
    }
}
