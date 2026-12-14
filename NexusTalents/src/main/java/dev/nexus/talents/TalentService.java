package dev.nexus.talents;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;

/**
 * Talent trees for players. Other plugins add trees ({@link #registerTree}) and effect types ({@link #registerEffect}) and hand out points
 * ({@link #grant}); players spend points on nodes. The database is the truth: a point is spent, or refunded by a respec, in one transaction.
 */
public final class TalentService {

    public enum SpendOutcome { OK, NO_TREE, NO_NODE, MAXED, LOCKED, NO_POINTS, NOT_LOADED, BUSY, FAILED }

    public enum RespecOutcome { OK, NO_TREE, NOTHING, COOLDOWN, NO_FUNDS, NOT_LOADED, BUSY, FAILED }

    private record Handler(Plugin owner, EffectHandler handler) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final TalentStore store;
    private final MessageBundle messages;
    private final EffectEngine engine;
    private volatile TalentSettings settings;
    private final Map<String, Tree> fileTrees = new LinkedHashMap<>();
    private final Map<String, Tree> apiTrees = new LinkedHashMap<>();
    private final Map<String, Handler> handlers = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Integer>> points = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, TalentStore.Rank>> ranks = new ConcurrentHashMap<>();
    private final Map<UUID, Semaphore> gates = new ConcurrentHashMap<>();

    public static final String RESPEC_COOLDOWN = "talents:respec";

    public TalentService(Plugin plugin, NexusAPI nexus, TalentStore store, MessageBundle messages, TalentSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.settings = settings;
        this.engine = new EffectEngine(plugin);
    }

    public TalentStore store() {
        return store;
    }

    public TalentSettings settings() {
        return settings;
    }

    public void update(TalentSettings s) {
        this.settings = s;
    }

    // ---- trees ----

    /** Replaces the trees of trees.yml. Effects that point to nothing are reported and left out. */
    public void loadFileTrees(ConfigFile file) {
        fileTrees.clear();
        for (Tree t : TreeParser.parse(file.raw(), plugin, plugin.getLogger()).values()) {
            Tree clean = withoutBrokenEffects(t);
            if (!apiTrees.containsKey(clean.id())) {
                fileTrees.put(clean.id(), clean);
            }
        }
    }

    private Tree withoutBrokenEffects(Tree t) {
        List<Tree.Node> nodes = new ArrayList<>();
        for (Tree.Node n : t.nodes()) {
            List<Tree.Effect> ok = new ArrayList<>();
            for (Tree.Effect e : n.effects()) {
                String problem = EffectEngine.problem(e);
                if (problem != null) {
                    plugin.getLogger().warning("Talent " + t.id() + "/" + n.id() + ": " + problem + "; that effect is ignored.");
                } else if (!EffectEngine.builtin(e.type()) && !handlers.containsKey(e.type()) && !e.type().contains(":")) {
                    plugin.getLogger().warning("Talent " + t.id() + "/" + n.id() + ": unknown effect type '" + e.type() + "'; that effect is ignored.");
                } else {
                    ok.add(e);
                }
            }
            nodes.add(new Tree.Node(n.id(), n.name(), n.icon(), n.description(), n.row(), n.col(), n.cost(), n.maxRank(), n.requires(), List.copyOf(ok)));
        }
        return new Tree(t.id(), t.name(), t.icon(), t.pool(), List.copyOf(nodes), t.owner());
    }

    /** Adds a tree from another plugin. Returns false (and logs) if the tree is invalid or its id is taken. */
    public boolean registerTree(Plugin owner, Tree tree) {
        String problem = TreeParser.check(tree);
        if (problem != null) {
            plugin.getLogger().warning("Talent tree " + tree.id() + " from " + owner.getName() + " refused: " + problem);
            return false;
        }
        if (apiTrees.containsKey(tree.id()) || fileTrees.containsKey(tree.id())) {
            plugin.getLogger().warning("Talent tree " + tree.id() + " from " + owner.getName() + " refused: the id is taken.");
            return false;
        }
        apiTrees.put(tree.id(), new Tree(tree.id(), tree.name(), tree.icon(), tree.pool(), tree.nodes(), owner));
        return true;
    }

    /** Removes everything a plugin registered, the effects of its trees are taken off the players first. */
    public void unregisterOwner(Plugin owner) {
        for (Tree t : new ArrayList<>(apiTrees.values())) {
            if (t.owner() == owner) {
                for (Player p : plugin.getServer().getOnlinePlayers()) {
                    removeTree(p, t);
                }
                apiTrees.remove(t.id());
            }
        }
        handlers.values().removeIf(h -> h.owner() == owner);
    }

    public boolean registerEffect(Plugin owner, String type, EffectHandler handler) {
        String t = type.toLowerCase(java.util.Locale.ROOT);
        if (!t.contains(":") || EffectEngine.builtin(t) || handlers.containsKey(t)) {
            return false;
        }
        handlers.put(t, new Handler(owner, handler));
        return true;
    }

    public Optional<Tree> tree(String id) {
        Tree t = id == null ? null : fileTrees.get(id.toLowerCase(java.util.Locale.ROOT));
        if (t == null && id != null) {
            t = apiTrees.get(id.toLowerCase(java.util.Locale.ROOT));
        }
        return Optional.ofNullable(t);
    }

    public List<Tree> trees() {
        List<Tree> all = new ArrayList<>(fileTrees.values());
        all.addAll(apiTrees.values());
        return all;
    }

    // ---- reading ----

    public int rank(UUID id, String tree, String node) {
        TalentStore.Rank r = ranks.getOrDefault(id, Map.of()).get(tree + "/" + node);
        return r == null ? 0 : r.rank();
    }

    public int points(UUID id, String pool) {
        return points.getOrDefault(id, Map.of()).getOrDefault(pool, 0);
    }

    public boolean loaded(UUID id) {
        return points.containsKey(id) && ranks.containsKey(id);
    }

    public int spentIn(UUID id, String tree) {
        int n = 0;
        for (var e : ranks.getOrDefault(id, Map.of()).entrySet()) {
            if (e.getKey().startsWith(tree + "/")) {
                n += e.getValue().spent();
            }
        }
        return n;
    }

    /** Whether the player meets the prerequisites of the node (in the cache). */
    public boolean unlocked(UUID id, Tree tree, Tree.Node node) {
        for (Tree.Req r : node.requires()) {
            if (rank(id, tree.id(), r.node()) < r.rank()) {
                return false;
            }
        }
        return true;
    }

    // ---- loading ----

    public CompletableFuture<Void> load(Player p) {
        UUID id = p.getUniqueId();
        return store.pointsOf(id).thenCombine(store.ranksOf(id), (pts, rks) -> {
            points.put(id, new ConcurrentHashMap<>(pts));
            ranks.put(id, new ConcurrentHashMap<>(rks));
            return (Void) null;
        }).thenAccept(v -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                applyAll(p);
            }
        }));
    }

    public void unload(UUID id) {
        points.remove(id);
        ranks.remove(id);
        gates.remove(id);
        engine.forget(id);
    }

    // ---- points ----

    /** Gives (or with a negative number takes) points of a pool; the balance never drops below zero. Completes with the new balance. */
    public CompletableFuture<Integer> grant(UUID id, String pool, int amount) {
        return store.grant(id, pool.toLowerCase(java.util.Locale.ROOT), amount).thenApply(now -> {
            Map<String, Integer> mine = points.get(id);
            if (mine != null) {
                mine.put(pool.toLowerCase(java.util.Locale.ROOT), now);
            }
            return now;
        });
    }

    private Semaphore gate(UUID id) {
        return gates.computeIfAbsent(id, k -> new Semaphore(1));
    }

    // ---- spending ----

    public CompletableFuture<SpendOutcome> spend(Player p, String treeId, String nodeId) {
        Tree tree = tree(treeId).orElse(null);
        if (tree == null) {
            return done(SpendOutcome.NO_TREE);
        }
        Tree.Node node = tree.node(nodeId).orElse(null);
        if (node == null) {
            return done(SpendOutcome.NO_NODE);
        }
        UUID id = p.getUniqueId();
        if (!loaded(id)) {
            return done(SpendOutcome.NOT_LOADED);
        }
        Semaphore g = gate(id);
        if (!g.tryAcquire()) {
            return done(SpendOutcome.BUSY);
        }
        return store.spend(id, tree, node).thenApply(r -> {
            switch (r.result()) {
                case OK -> {
                    ranks.computeIfAbsent(id, k -> new ConcurrentHashMap<>()).merge(tree.id() + "/" + node.id(), new TalentStore.Rank(r.rank(), node.cost()),
                            (old, ignored) -> new TalentStore.Rank(r.rank(), old.spent() + node.cost()));
                    points.computeIfAbsent(id, k -> new ConcurrentHashMap<>()).put(tree.pool(), r.balance());
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (p.isOnline()) {
                            applyNode(p, tree, node, r.rank(), true);
                            plugin.getServer().getPluginManager().callEvent(new TalentChangedEvent(p, tree.id(), node.id(), r.rank()));
                        }
                    });
                    return SpendOutcome.OK;
                }
                case MAXED -> {
                    return SpendOutcome.MAXED;
                }
                case LOCKED -> {
                    return SpendOutcome.LOCKED;
                }
                default -> {
                    return SpendOutcome.NO_POINTS;
                }
            }
        }).exceptionally(t -> {
            plugin.getLogger().log(Level.SEVERE, "Could not spend a talent point for " + p.getName(), t);
            return SpendOutcome.FAILED;
        }).whenComplete((r, t) -> g.release());
    }

    // ---- respec ----

    /** Gives back every point of one tree (or all trees when {@code treeId} is null) and removes their effects. */
    public CompletableFuture<RespecOutcome> respec(Player p, String treeId, boolean staff) {
        UUID id = p.getUniqueId();
        Map<String, String> poolOfTree = new LinkedHashMap<>();
        if (treeId == null) {
            trees().forEach(t -> poolOfTree.put(t.id(), t.pool()));
        } else {
            Tree t = tree(treeId).orElse(null);
            if (t == null) {
                return done(RespecOutcome.NO_TREE);
            }
            poolOfTree.put(t.id(), t.pool());
        }
        if (!loaded(id)) {
            return done(RespecOutcome.NOT_LOADED);
        }
        int spent = poolOfTree.keySet().stream().mapToInt(t -> spentIn(id, t)).sum();
        boolean any = ranks.getOrDefault(id, Map.of()).keySet().stream().anyMatch(k -> poolOfTree.containsKey(k.substring(0, k.indexOf('/'))));
        if (!any) {
            return done(RespecOutcome.NOTHING);
        }
        if (!staff && nexus.cooldowns().remaining(id, RESPEC_COOLDOWN) > 0) {
            return done(RespecOutcome.COOLDOWN);
        }
        Semaphore g = gate(id);
        if (!g.tryAcquire()) {
            return done(RespecOutcome.BUSY);
        }
        return store.respecsUsed(id).thenCompose(used -> {
            boolean free = staff || used < settings.respecFreeUses();
            double cost = free ? 0 : settings.respecCost() + settings.respecCostPerPoint() * spent;
            boolean charge = cost > 0 && nexus.economy().isAvailable();
            if (charge && !nexus.economy().withdraw(p, cost).success()) {
                return done(RespecOutcome.NO_FUNDS);
            }
            return store.reset(id, poolOfTree).thenCompose(refunds -> {
                if (refunds.isEmpty()) {
                    if (charge) {
                        nexus.economy().deposit(p, cost);
                    }
                    return done(RespecOutcome.NOTHING);
                }
                Map<String, TalentStore.Rank> removed = new HashMap<>();
                Map<String, TalentStore.Rank> mine = ranks.computeIfAbsent(id, k -> new ConcurrentHashMap<>());
                for (String key : new ArrayList<>(mine.keySet())) {
                    if (poolOfTree.containsKey(key.substring(0, key.indexOf('/')))) {
                        removed.put(key, mine.remove(key));
                    }
                }
                Map<String, Integer> pts = points.computeIfAbsent(id, k -> new ConcurrentHashMap<>());
                for (TalentStore.Refund r : refunds) {
                    pts.merge(r.pool(), r.points(), Integer::sum);
                }
                CompletableFuture<Void> mark = staff ? done(null) : (used < settings.respecFreeUses() ? store.countRespec(id) : done(null));
                if (!staff && settings.respecCooldownHours() > 0) {
                    nexus.cooldowns().setPersistent(id, RESPEC_COOLDOWN, settings.respecCooldownHours() * 3_600_000L);
                }
                return mark.thenApply(v -> {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (p.isOnline()) {
                            for (String t : poolOfTree.keySet()) {
                                tree(t).ifPresent(tree -> removeTree(p, tree));
                                plugin.getServer().getPluginManager().callEvent(new TalentChangedEvent(p, t, null, 0));
                            }
                        }
                    });
                    return RespecOutcome.OK;
                });
            }).exceptionally(t -> {
                plugin.getLogger().log(Level.SEVERE, "Could not reset the talents of " + p.getName(), t);
                if (charge) {
                    nexus.economy().deposit(p, cost);
                }
                return RespecOutcome.FAILED;
            });
        }).whenComplete((r, t) -> g.release());
    }

    /** The cost a respec would have for the player right now (0 when free). */
    public CompletableFuture<Double> respecCost(Player p) {
        UUID id = p.getUniqueId();
        int spent = trees().stream().mapToInt(t -> spentIn(id, t.id())).sum();
        return store.respecsUsed(id).thenApply(used -> used < settings.respecFreeUses() ? 0.0 : settings.respecCost() + settings.respecCostPerPoint() * spent);
    }

    // ---- effects ----

    /** Restores every effect of the player (join, respawn, reload). Nothing here costs a point or runs a one-off command. */
    public void applyAll(Player p) {
        engine.purge(p);
        UUID id = p.getUniqueId();
        for (Tree t : trees()) {
            for (Tree.Node n : t.nodes()) {
                int rank = rank(id, t.id(), n.id());
                if (rank > 0) {
                    applyNode(p, t, n, rank, false);
                }
            }
        }
    }

    private void applyNode(Player p, Tree tree, Tree.Node node, int rank, boolean fresh) {
        for (int i = 0; i < node.effects().size(); i++) {
            Tree.Effect e = node.effects().get(i);
            Handler h = handlers.get(e.type());
            if (h != null) {
                try {
                    h.handler().apply(p, tree, node, e, rank, fresh);
                } catch (RuntimeException ex) {
                    plugin.getLogger().log(Level.WARNING, "Effect " + e.type() + " of " + tree.id() + "/" + node.id() + " failed for " + p.getName(), ex);
                }
            } else {
                engine.apply(p, tree, node, e, i, rank, fresh);
            }
        }
    }

    private void removeTree(Player p, Tree tree) {
        for (Tree.Node n : tree.nodes()) {
            for (int i = 0; i < n.effects().size(); i++) {
                Tree.Effect e = n.effects().get(i);
                Handler h = handlers.get(e.type());
                if (h != null) {
                    try {
                        h.handler().remove(p, tree, n, e);
                    } catch (RuntimeException ex) {
                        plugin.getLogger().log(Level.WARNING, "Effect " + e.type() + " of " + tree.id() + "/" + n.id() + " could not be removed for " + p.getName(), ex);
                    }
                } else {
                    engine.remove(p, tree, n, e, i);
                }
            }
        }
    }

    /** Called every few seconds: potion effects the player lost are put back. */
    public int restore(Player p) {
        return engine.restorePotions(p);
    }

    public Map<String, Integer> ranksOf(UUID id, String treeId) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : ranks.getOrDefault(id, Map.of()).entrySet()) {
            if (e.getKey().startsWith(treeId + "/")) {
                out.put(e.getKey().substring(treeId.length() + 1), e.getValue().rank());
            }
        }
        return out;
    }

    private static <T> CompletableFuture<T> done(T v) {
        return CompletableFuture.completedFuture(v);
    }
}
