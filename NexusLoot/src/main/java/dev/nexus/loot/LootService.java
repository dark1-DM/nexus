package dev.nexus.loot;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.loot.distribution.DistributionMode;
import dev.nexus.loot.distribution.Distributor;
import dev.nexus.loot.distribution.LootPool;
import dev.nexus.loot.menu.NeedGreedRun;
import dev.nexus.loot.menu.PoolSession;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** Loot tables, rolls and group distribution. Rolling and giving happen on the main thread. */
public final class LootService implements Listener {

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final PityStore pity;
    private volatile LootSettings settings;
    private volatile Map<String, LootTable> fileTables = Map.of();
    private final Map<String, LootTable> runtimeTables = new ConcurrentHashMap<>();
    private volatile LootEngine engine;
    private final Map<String, Integer> robinIndex = new ConcurrentHashMap<>();
    private final Random random;
    private java.util.function.Function<Player, String> seasonLookup = p -> null;

    public LootService(Plugin plugin, NexusAPI nexus, PityStore pity, LootSettings settings, Random random) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.pity = pity;
        this.random = random == null ? ThreadLocalRandom.current() : random;
        update(settings, Map.of());
    }

    public void update(LootSettings settings, Map<String, LootTable> tables) {
        this.settings = settings;
        this.fileTables = Map.copyOf(tables);
        this.engine = new LootEngine(this::table, settings.maxNesting(), settings.maxPicksPerTable(), settings.maxEntriesPerRoll());
    }

    public LootSettings settings() {
        return settings;
    }

    public PityStore pity() {
        return pity;
    }

    /** Sets how a player's current season is found (NexusSeasons installed); null result = none. */
    public void seasonLookup(java.util.function.Function<Player, String> lookup) {
        this.seasonLookup = lookup;
    }

    public LootTable table(String id) {
        LootTable t = runtimeTables.get(id);
        return t != null ? t : fileTables.get(id);
    }

    public List<String> tableIds() {
        TreeMap<String, LootTable> all = new TreeMap<>(fileTables);
        all.putAll(runtimeTables);
        return List.copyOf(all.keySet());
    }

    /** Registers a table from code; false when the id is already used by a table registered the same way. */
    public boolean registerTable(LootTable table) {
        return runtimeTables.putIfAbsent(table.id(), table) == null;
    }

    public void unregisterTable(String id) {
        runtimeTables.remove(id);
    }

    /** A context for a player with the season and luck filled in. */
    public LootContext context(Player player) {
        LootContext ctx = LootContext.of(player);
        String season = seasonLookup.apply(player);
        if (season != null) {
            ctx = ctx.withSeason(season);
        }
        try {
            ctx = ctx.withRegions(nexus.regions().regionsAt(player.getLocation()).stream().map(r -> r.id()).collect(java.util.stream.Collectors.toSet()));
        } catch (RuntimeException ignored) {
            // no region provider
        }
        return ctx;
    }

    // ------------------------------------------------------------------ rolling

    /** Rolls a table. Unknown ids give an empty result. Updates the player's pity counters. */
    public LootResult roll(String tableId, LootContext ctx) {
        LootTable t = table(tableId);
        if (t == null) {
            return LootResult.EMPTY;
        }
        UUID who = ctx.player() == null ? null : ctx.player().getUniqueId();
        LootResult r = engine.roll(t, ctx, random, who == null ? LootEngine.Pity.NONE : pity.forPlayer(who));
        if (settings.auditSample() > 0 && random.nextDouble() < settings.auditSample()) {
            pity.audit(who, tableId, r.entries(), null);
        }
        return r;
    }

    /**
     * Rolls at most once per {@code key} (a retried event cannot roll twice). The key is claimed in the shared database first;
     * a repeated key completes with {@code replayed} true and an empty bundle. Call {@link #releaseKey} if you could not deliver.
     */
    public CompletableFuture<LootResult> rollOnce(String key, String tableId, LootContext ctx) {
        CompletableFuture<LootResult> out = new CompletableFuture<>();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                if (!nexus.once().claim("loot", key, tableId)) {
                    out.complete(new LootResult(RewardBundle.EMPTY, List.of(), true));
                    return;
                }
            } catch (SQLException e) {
                out.completeExceptionally(e);
                return;
            }
            Runnable roll = () -> {
                try {
                    LootResult r = roll(tableId, ctx);
                    if (settings.auditSample() > 0) {
                        pity.audit(ctx.player() == null ? null : ctx.player().getUniqueId(), tableId, r.entries(), key);
                    }
                    out.complete(r);
                } catch (RuntimeException e) {
                    releaseKey(key);
                    out.completeExceptionally(e);
                }
            };
            Bukkit.getScheduler().runTask(plugin, roll);
        });
        return out;
    }

    public void releaseKey(String key) {
        try {
            nexus.once().release("loot", key);
        } catch (SQLException ignored) {
            // the key stays claimed; callers use a new key for a new attempt
        }
    }

    /** Hands a result to a player (items that do not fit drop at their feet). */
    public void give(Player player, LootResult result) {
        result.bundle().give(nexus, player, RewardBundle.Overflow.DROP, null);
    }

    // ------------------------------------------------------------------ simulation and preview

    /** Rolls {@code n} times with the given context and counts how often each entry id came up (no rewards are given, pity is not touched). */
    public Map<String, Integer> simulate(String tableId, LootContext ctx, int n) {
        LootTable t = table(tableId);
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (t == null) {
            return counts;
        }
        int rolls = Math.max(1, Math.min(n, settings.simulateMax()));
        for (int i = 0; i < rolls; i++) {
            for (String id : engine.roll(t, ctx, random, LootEngine.Pity.NONE).entries()) {
                counts.merge(id, 1, Integer::sum);
            }
        }
        return counts;
    }

    public List<Map.Entry<LootEntry, Double>> chances(String tableId, LootContext ctx) {
        LootTable t = table(tableId);
        return t == null ? List.of() : LootEngine.chances(t, ctx);
    }

    // ------------------------------------------------------------------ groups

    /**
     * Rolls {@code tableId} for a group and shares it by the table's {@link DistributionMode}. {@code damage} is only used by
     * DAMAGE_RANKED (players missing from it count as 0). Returns the per-player share for the modes that decide at once
     * (PERSONAL, ROUND_ROBIN, DAMAGE_RANKED; already given) and an empty map for SHARED_POOL and NEED_GREED, which finish later.
     */
    public Map<UUID, RewardBundle> distribute(String tableId, List<Player> group, Map<UUID, Double> damage) {
        LootTable t = table(tableId);
        if (t == null || group.isEmpty()) {
            return Map.of();
        }
        Map<UUID, RewardBundle> shares = new LinkedHashMap<>();
        switch (t.mode()) {
            case PERSONAL -> {
                for (Player p : group) {
                    LootResult r = roll(tableId, context(p).withPartySize(group.size()));
                    shares.put(p.getUniqueId(), r.bundle());
                }
            }
            case ROUND_ROBIN -> {
                LootResult r = roll(tableId, context(group.getFirst()).withPartySize(group.size()).withLuck(averageLuck(group)));
                List<UUID> ids = group.stream().map(Player::getUniqueId).toList();
                String key = tableId + "/" + ids.stream().sorted().map(UUID::toString).reduce("", String::concat);
                Distributor.RoundRobin rr = Distributor.roundRobin(r.bundle(), ids, robinIndex.getOrDefault(key, 0));
                robinIndex.put(key, rr.nextIndex());
                shares.putAll(rr.shares());
            }
            case DAMAGE_RANKED -> {
                LootResult r = roll(tableId, context(group.getFirst()).withPartySize(group.size()).withLuck(averageLuck(group)));
                Map<UUID, Double> dmg = new LinkedHashMap<>();
                group.forEach(p -> dmg.put(p.getUniqueId(), damage == null ? 0.0 : damage.getOrDefault(p.getUniqueId(), 0.0)));
                shares.putAll(Distributor.damageRanked(r.bundle(), dmg));
            }
            case SHARED_POOL, NEED_GREED -> {
                LootResult r = roll(tableId, context(group.getFirst()).withPartySize(group.size()).withLuck(averageLuck(group)));
                // money, xp and commands are shared at once; the items wait for the group
                List<UUID> ids = group.stream().map(Player::getUniqueId).toList();
                shares.putAll(Distributor.roundRobin(dev.nexus.loot.Bundles.withoutItems(r.bundle()), ids, 0).shares());
                deliver(shares);
                List<org.bukkit.inventory.ItemStack> items = r.bundle().items();
                if (!items.isEmpty()) {
                    if (t.mode() == DistributionMode.SHARED_POOL) {
                        new PoolSession(this, plugin, new LootPool(items, java.util.Set.copyOf(ids),
                                System.currentTimeMillis() + settings.poolSeconds() * 1000L), group).open();
                    } else {
                        new NeedGreedRun(this, plugin, items, group, random).start();
                    }
                }
                return Map.of();
            }
        }
        deliver(shares);
        return shares;
    }

    private void deliver(Map<UUID, RewardBundle> shares) {
        shares.forEach((id, bundle) -> {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                bundle.give(nexus, p, RewardBundle.Overflow.DROP, null);
            }
        });
    }

    public void giveItem(Player player, org.bukkit.inventory.ItemStack item) {
        new RewardBundle(List.of(item), 0, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of())
                .give(nexus, player, RewardBundle.Overflow.DROP, null);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    private static double averageLuck(List<Player> group) {
        double sum = 0;
        for (Player p : group) {
            var attr = p.getAttribute(org.bukkit.attribute.Attribute.LUCK);
            sum += attr == null ? 0 : attr.getValue();
        }
        return sum / group.size();
    }

    // ------------------------------------------------------------------ pity lifecycle

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                pity.load(id);
            } catch (SQLException e) {
                plugin.getLogger().warning("Could not load loot pity of " + event.getPlayer().getName() + ": " + e.getMessage());
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pity.unload(event.getPlayer().getUniqueId());
    }

    public Optional<LootTable> find(String id) {
        return Optional.ofNullable(table(id));
    }
}
