package dev.nexus.reputation;

import dev.nexus.core.event.DealCompletedEvent;
import dev.nexus.core.social.BlockList;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Rating rules and the score. Other plugins read it through the service registered with the ServicesManager. */
public final class ReputationService {

    public enum Result { OK, SELF, TOO_NEW, NO_DEAL, COOLDOWN, BLOCKED, FAILED }

    public record Outcome(Result result, long retryAtMs) {
    }

    private final Plugin plugin;
    private final RepStore store;
    private volatile ReputationSettings settings;

    public ReputationService(Plugin plugin, RepStore store, ReputationSettings settings) {
        this.plugin = plugin;
        this.store = store;
        this.settings = settings;
    }

    public RepStore store() {
        return store;
    }

    public ReputationSettings settings() {
        return settings;
    }

    public void update(ReputationSettings s) {
        this.settings = s;
    }

    public CompletableFuture<Integer> score(UUID player) {
        return store.score(player);
    }

    public String level(int score) {
        return settings.levelName(score);
    }

    static String clean(String comment, int max) {
        if (comment == null) {
            return "";
        }
        String s = comment.replaceAll("[<>\\p{Cntrl}]", "").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private long playtimeMs(Player p) {
        try {
            return p.getStatistic(Statistic.PLAY_ONE_MINUTE) * 50L;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** value is +1 or -1. Must be called off or on the main thread; the database work runs asynchronously. */
    public CompletableFuture<Outcome> rate(Player rater, UUID target, int value, String comment) {
        ReputationSettings s = settings;
        if (rater.getUniqueId().equals(target)) {
            return CompletableFuture.completedFuture(new Outcome(Result.SELF, 0));
        }
        if (playtimeMs(rater) < s.minPlaytimeMs()) {
            return CompletableFuture.completedFuture(new Outcome(Result.TOO_NEW, 0));
        }
        BlockList list = plugin.getServer().getServicesManager().load(BlockList.class);
        if (list != null && list.blocked(target, rater.getUniqueId())) {
            return CompletableFuture.completedFuture(new Outcome(Result.BLOCKED, 0));
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (s.requireDeal() && !store.hadDeal(rater.getUniqueId(), target)) {
                    return new Outcome(Result.NO_DEAL, 0);
                }
                long now = System.currentTimeMillis();
                long r = store.rate(rater.getUniqueId(), rater.getName(), target, value > 0 ? 1 : -1, clean(comment, s.maxComment()), now, s.pairCooldownMs()).join();
                return r < 0 ? new Outcome(Result.COOLDOWN, -r + s.pairCooldownMs()) : new Outcome(Result.OK, 0);
            } catch (SQLException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not save a rating", e);
                return new Outcome(Result.FAILED, 0);
            }
        });
    }

    /** Called for every finished deal: both sides earn points, capped per pair and per player per day. */
    public int onDeal(DealCompletedEvent e) {
        ReputationSettings s = settings;
        if (s.dealPoints() <= 0 || e.cents() < s.minDealCents() || e.seller().equals(e.buyer())) {
            return 0;
        }
        try {
            return store.deal(e.seller(), e.buyer(), s.dealPoints(), e.cents(), e.source(), System.currentTimeMillis(), s.dealPairPerDay(), s.dealDailyCap());
        } catch (SQLException ex) {
            plugin.getLogger().log(Level.WARNING, "Could not record a deal", ex);
            return 0;
        }
    }
}
