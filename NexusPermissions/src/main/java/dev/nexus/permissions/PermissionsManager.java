package dev.nexus.permissions;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.permissions.model.Calculator;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.Track;
import dev.nexus.permissions.model.User;
import dev.nexus.permissions.storage.PermissionStore;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Holds groups, tracks and the data of online players in memory, applies each player's effective permissions as one
 * {@link PermissionAttachment} (so a permission check stays a map lookup), and writes every change to the database
 * and the network change log.
 * <p>
 * Threads: memory is read from any thread (immutable snapshots in concurrent maps) and replaced on the main thread;
 * database work runs on NexusCore's database threads, a player's own data in that player's order.
 */
public final class PermissionsManager implements Listener {

    /** Outcome of a change made through a command, the GUI or the API. */
    public enum Result { OK, UNCHANGED, NO_GROUP, GROUP_EXISTS, NO_TRACK, TRACK_EXISTS, NOT_ON_TRACK, END_OF_TRACK,
        INVALID_NAME, IN_USE, NO_USER, FAILED }

    private final NexusPermissions plugin;
    private final java.util.concurrent.atomic.AtomicBoolean polling = new java.util.concurrent.atomic.AtomicBoolean();
    private final PermissionStore store;
    private final DatabaseService db;
    /** Identifies this server process in the change log, so it skips its own changes. */
    private final String instance = UUID.randomUUID().toString();

    private volatile Map<String, Group> groups = Map.of();
    private volatile Map<String, Track> tracks = Map.of();
    private final Map<UUID, User> users = new ConcurrentHashMap<>();
    private final Map<UUID, Calculator.Result> results = new ConcurrentHashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new ConcurrentHashMap<>();
    private final Set<String> storedKeys = ConcurrentHashMap.newKeySet();
    private volatile Set<String> known = Set.of();
    private volatile long lastChange;
    private volatile Settings settings;
    private Field attachmentMap;
    private boolean attachmentReflectionWarned;

    public record Settings(String server, String defaultGroup, boolean denyLoginOnError, String loginErrorMessage) {
    }

    public PermissionsManager(NexusPermissions plugin, PermissionStore store, Settings settings) {
        this.plugin = plugin;
        this.store = store;
        this.db = store.db();
        this.settings = settings;
        try {
            attachmentMap = PermissionAttachment.class.getDeclaredField("permissions");
            attachmentMap.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            attachmentMap = null; // falls back to setPermission per node (slower, same result)
        }
    }

    public void update(Settings settings) {
        this.settings = settings;
    }

    public Settings settings() {
        return settings;
    }

    public String instance() {
        return instance;
    }

    // ---- start-up ----

    /** Loads groups, tracks and stored keys (blocking: start-up only) and makes sure the default group exists. */
    public void loadAllBlocking() throws SQLException {
        db.run(c -> {
            Map<String, Group> loaded = store.loadGroups(c);
            if (!loaded.containsKey(settings.defaultGroup())) {
                Group def = new Group(settings.defaultGroup(), 0, null, List.of());
                store.saveGroup(c, def);
                loaded = new LinkedHashMap<>(loaded);
                loaded.put(def.name(), def);
            }
            groups = Map.copyOf(loaded);
            tracks = Map.copyOf(store.loadTracks(c));
            storedKeys.addAll(store.allKeys(c));
            lastChange = store.latestChange(c);
        });
        refreshKnown();
    }

    // ---- reads (any thread) ----

    public Map<String, Group> groups() {
        return groups;
    }

    public Optional<Group> group(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(groups.get(name.toLowerCase(Locale.ROOT)));
    }

    public Map<String, Track> tracks() {
        return tracks;
    }

    public Optional<Track> track(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(tracks.get(name.toLowerCase(Locale.ROOT)));
    }

    /** Cached data of an online (or recently looked-up) player. */
    public Optional<User> user(UUID uuid) {
        return Optional.ofNullable(users.get(uuid));
    }

    /** Effective result of an online player in their current world. */
    public Optional<Calculator.Result> result(UUID uuid) {
        return Optional.ofNullable(results.get(uuid));
    }

    /** Works out a player's permissions in any world (Vault asks for other worlds). */
    public Calculator.Result calculate(User user, String world) {
        return Calculator.calculate(user, groups::get, settings.defaultGroup(), settings.server(), world,
                System.currentTimeMillis(), known);
    }

    /** A group's own effective permissions, as if a player were in only that group. */
    public Calculator.Result calculateGroup(String group, String world) {
        User probe = new User(new UUID(0, 0), "", group, List.of(PermNode.parent(group)));
        return calculate(probe, world);
    }

    /** Loads a player's data (cached when online). Creates nothing. */
    public CompletableFuture<Optional<User>> lookup(UUID uuid) {
        User cached = users.get(uuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }
        return db.forPlayer(uuid).queryAsync(c -> store.loadUser(c, uuid));
    }

    /**
     * Finds a player by name: online, then stored by NexusPermissions, then known to the server. Completes with
     * empty when nobody by that name ever joined.
     */
    public CompletableFuture<Optional<UUID>> resolve(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return CompletableFuture.completedFuture(Optional.of(online.getUniqueId()));
        }
        try {
            return CompletableFuture.completedFuture(Optional.of(UUID.fromString(name)));
        } catch (IllegalArgumentException notUuid) {
            // a name
        }
        return db.queryAsync(c -> store.findUser(c, name)).thenApply(found -> {
            if (found.isPresent()) {
                return found;
            }
            OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
            return cached != null && cached.hasPlayedBefore() ? Optional.of(cached.getUniqueId()) : Optional.<UUID>empty();
        });
    }

    // ---- players ----

    @EventHandler(priority = EventPriority.LOW)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        UUID uuid = event.getUniqueId();
        String name = event.getName();
        try {
            User user = db.forPlayer(uuid).transactionAsync(c -> {
                Optional<User> stored = store.loadUser(c, uuid);
                User u = stored.orElseGet(() -> new User(uuid, name, null,
                        List.of(PermNode.parent(settings.defaultGroup()))));
                if (stored.isEmpty()) {
                    store.saveUser(c, u);
                    store.setNode(c, PermissionStore.USER, uuid.toString(), PermNode.parent(settings.defaultGroup()));
                } else if (!name.equals(u.name())) {
                    u = u.withName(name);
                    store.saveUser(c, u);
                }
                return u;
            }).get(10, TimeUnit.SECONDS);
            users.put(uuid, user);
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load permissions of " + name + " (" + uuid + ")", e);
            if (settings.denyLoginOnError()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                        net.kyori.adventure.text.Component.text(settings.loginErrorMessage()));
            }
        }
    }

    /** LOWEST, so other plugins' join handlers already see the right permissions. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    /** Applies a joining player's permissions, loading them first if pre-login didn't. Main thread. */
    public void load(Player p) {
        if (users.containsKey(p.getUniqueId())) {
            apply(p);
            return;
        }
        // Loaded before this plugin started (a reload or a late start): load now, default group meanwhile.
        UUID uuid = p.getUniqueId();
        String name = p.getName();
        db.forPlayer(uuid).transactionAsync(c -> {
            Optional<User> stored = store.loadUser(c, uuid);
            if (stored.isPresent()) {
                return stored.get();
            }
            User u = new User(uuid, name, null, List.of(PermNode.parent(settings.defaultGroup())));
            store.saveUser(c, u);
            store.setNode(c, PermissionStore.USER, uuid.toString(), PermNode.parent(settings.defaultGroup()));
            return u;
        }).whenComplete((u, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (e != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not load permissions of " + name, e);
                return;
            }
            Player now = Bukkit.getPlayer(uuid);
            if (now != null) {
                users.put(uuid, u);
                apply(now);
            }
        }));
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        apply(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        PermissionAttachment a = attachments.remove(uuid);
        if (a != null) {
            try {
                a.remove();
            } catch (IllegalArgumentException ignored) {
                // already removed by the server
            }
        }
        results.remove(uuid);
        users.remove(uuid);
    }

    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        // New plugin permissions: wildcards must cover them too.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (refreshKnown()) {
                applyAll();
            }
        });
    }

    /** Recalculates and applies one online player's permissions. Main thread. */
    public void apply(Player player) {
        User user = users.get(player.getUniqueId());
        if (user == null) {
            return;
        }
        Calculator.Result result = calculate(user, player.getWorld().getName());
        results.put(player.getUniqueId(), result);
        PermissionAttachment old = attachments.get(player.getUniqueId());
        if (old != null) {
            Map<String, Boolean> current = old.getPermissions();
            if (current.equals(result.permissions())) {
                return; // nothing to do; no recalculation of every permission on the server
            }
            try {
                old.remove();
            } catch (IllegalArgumentException ignored) {
                // removed by the server meanwhile
            }
        }
        PermissionAttachment attachment = player.addAttachment(plugin);
        fill(attachment, result.permissions());
        attachments.put(player.getUniqueId(), attachment);
        player.recalculatePermissions();
        player.updateCommands();
    }

    /**
     * Orders the calculated values for Bukkit: permissions with children first (the deepest trees first), plain ones
     * last. Bukkit applies an attachment's entries in order and a later entry overwrites what an earlier entry's
     * children set, so the calculated value of a node always beats a value it would get as someone's child
     * (e.g. nexusperms.command.import=false still holds when nexusperms.admin=true gives it as a child).
     */
    static Map<String, Boolean> bukkitOrder(Map<String, Boolean> permissions) {
        Map<String, Integer> depth = new java.util.HashMap<>();
        for (String key : permissions.keySet()) {
            depth.put(key, childDepth(key, 0));
        }
        List<String> keys = new ArrayList<>(permissions.keySet());
        keys.sort(java.util.Comparator.comparingInt((String k) -> depth.get(k)).reversed().thenComparing(k -> k));
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String k : keys) {
            out.put(k, permissions.get(k));
        }
        return out;
    }

    private static int childDepth(String key, int level) {
        Permission perm = Bukkit.getPluginManager().getPermission(key);
        if (perm == null || perm.getChildren().isEmpty() || level > 8) {
            return 0;
        }
        int max = 0;
        for (String child : perm.getChildren().keySet()) {
            max = Math.max(max, childDepth(child, level + 1));
        }
        return max + 1;
    }

    @SuppressWarnings("unchecked")
    private void fill(PermissionAttachment attachment, Map<String, Boolean> unordered) {
        Map<String, Boolean> permissions = bukkitOrder(unordered);
        if (attachmentMap != null) {
            try {
                ((Map<String, Boolean>) attachmentMap.get(attachment)).putAll(permissions);
                return;
            } catch (ReflectiveOperationException | RuntimeException e) {
                attachmentMap = null;
                if (!attachmentReflectionWarned) {
                    attachmentReflectionWarned = true;
                    plugin.getLogger().warning("Setting permissions in one step failed (" + e + "); setting them one by one.");
                }
            }
        }
        permissions.forEach(attachment::setPermission);
    }

    public void applyAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            apply(p);
        }
    }

    /** Re-applies players whose temporary nodes have just run out. Main thread, every second. */
    public void checkExpiry() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Calculator.Result r = results.get(p.getUniqueId());
            if (r != null && r.nextExpiry() > 0 && r.nextExpiry() <= now) {
                apply(p);
            }
        }
    }

    /** Every permission declared by a plugin (and children) plus every stored node: what wildcards expand to. */
    boolean refreshKnown() {
        Set<String> out = new HashSet<>(storedKeys);
        for (Permission perm : Bukkit.getPluginManager().getPermissions()) {
            out.add(perm.getName().toLowerCase(Locale.ROOT));
            for (String child : perm.getChildren().keySet()) {
                out.add(child.toLowerCase(Locale.ROOT));
            }
        }
        out.removeIf(k -> k.startsWith("group.") || k.startsWith("prefix.") || k.startsWith("suffix.") || k.startsWith("meta."));
        boolean changed = !out.equals(known);
        known = Set.copyOf(out);
        return changed;
    }

    public Collection<String> knownPermissions() {
        return known;
    }

    // ---- changes: groups ----

    public CompletableFuture<Result> createGroup(String name, int weight) {
        if (!Group.validName(name)) {
            return CompletableFuture.completedFuture(Result.INVALID_NAME);
        }
        String n = name.toLowerCase(Locale.ROOT);
        if (groups.containsKey(n)) {
            return CompletableFuture.completedFuture(Result.GROUP_EXISTS);
        }
        return writeGroup(n, c -> store.saveGroup(c, new Group(n, weight, null, List.of())));
    }

    public CompletableFuture<Result> deleteGroup(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (!groups.containsKey(n)) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        if (n.equals(settings.defaultGroup())) {
            return CompletableFuture.completedFuture(Result.IN_USE);
        }
        return db.transactionAsync(c -> {
            store.deleteGroup(c, n);
            store.logChange(c, PermissionStore.ALL, "*", instance);
            return null;
        }).thenCompose(v -> reloadEverything()).thenApply(v -> Result.OK).exceptionally(this::failed);
    }

    public CompletableFuture<Result> setWeight(String name, int weight) {
        return group(name).map(g -> writeGroup(g.name(), c -> store.saveGroup(c, g.withWeight(weight))))
                .orElse(CompletableFuture.completedFuture(Result.NO_GROUP));
    }

    public CompletableFuture<Result> setDisplayName(String name, String display) {
        return group(name).map(g -> writeGroup(g.name(), c -> store.saveGroup(c, g.withDisplayName(display))))
                .orElse(CompletableFuture.completedFuture(Result.NO_GROUP));
    }

    public CompletableFuture<Result> setGroupNode(String name, PermNode node) {
        Optional<Group> g = group(name);
        if (g.isEmpty()) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        if (node.isGroup() && (groups.get(node.groupName()) == null)) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        if (node.isGroup() && inherits(node.groupName(), g.get().name())) {
            return CompletableFuture.completedFuture(Result.IN_USE); // would make a loop
        }
        if (g.get().nodes().contains(node)) {
            return CompletableFuture.completedFuture(Result.UNCHANGED);
        }
        storedKeys.add(node.key());
        return writeGroup(g.get().name(), c -> store.setNode(c, PermissionStore.GROUP, g.get().name(), node));
    }

    public CompletableFuture<Result> unsetGroupNode(String name, PermNode slot) {
        Optional<Group> g = group(name);
        if (g.isEmpty()) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        if (g.get().nodes().stream().noneMatch(n -> n.sameSlot(slot))) {
            return CompletableFuture.completedFuture(Result.UNCHANGED);
        }
        return writeGroup(g.get().name(), c -> store.unsetNode(c, PermissionStore.GROUP, g.get().name(), slot));
    }

    /** Removes every node of a group whose key starts with {@code type} (e.g. "prefix.") in this context. */
    public CompletableFuture<Result> clearGroupNodes(String name, String type, String server, String world) {
        Optional<Group> g = group(name);
        if (g.isEmpty()) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        List<PermNode> remove = g.get().nodes().stream().filter(n -> n.key().startsWith(type)
                && n.server().equals(new PermNode("x", true, server, world, 0).server())
                && n.world().equals(new PermNode("x", true, server, world, 0).world())).toList();
        if (remove.isEmpty()) {
            return CompletableFuture.completedFuture(Result.UNCHANGED);
        }
        return writeGroup(g.get().name(), c -> {
            for (PermNode n : remove) {
                store.unsetNode(c, PermissionStore.GROUP, g.get().name(), n);
            }
        });
    }

    /** True when {@code group} has {@code ancestor} somewhere above it (or is it). */
    public boolean inherits(String group, String ancestor) {
        Set<String> seen = new HashSet<>();
        List<String> todo = new ArrayList<>(List.of(group));
        while (!todo.isEmpty()) {
            String g = todo.removeLast();
            if (g.equals(ancestor)) {
                return true;
            }
            Group gr = groups.get(g);
            if (gr == null || !seen.add(g)) {
                continue;
            }
            for (PermNode n : gr.nodes()) {
                if (n.isGroup() && n.value()) {
                    todo.add(n.groupName());
                }
            }
        }
        return false;
    }

    private interface Write {
        void run(Connection c) throws SQLException;
    }

    private CompletableFuture<Result> writeGroup(String name, Write write) {
        return db.transactionAsync(c -> {
            write.run(c);
            store.logChange(c, PermissionStore.GROUP, name, instance);
            return store.loadGroup(c, name);
        }).thenCompose(loaded -> onMain(() -> {
            replaceGroup(name, loaded.orElse(null));
            fire(PermissionsChangeEvent.Kind.GROUP, name, false);
            return Result.OK;
        })).exceptionally(this::failed);
    }

    private void replaceGroup(String name, Group group) {
        Map<String, Group> copy = new LinkedHashMap<>(groups);
        if (group == null) {
            copy.remove(name);
        } else {
            copy.put(name, group);
            group.nodes().forEach(n -> storedKeys.add(n.key()));
        }
        groups = Map.copyOf(copy);
        refreshKnown();
        applyAll();
    }

    // ---- changes: users ----

    public CompletableFuture<Result> setUserNode(UUID uuid, PermNode node) {
        if (node.isGroup() && groups.get(node.groupName()) == null) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        storedKeys.add(node.key());
        return writeUser(uuid, c -> store.setNode(c, PermissionStore.USER, uuid.toString(), node));
    }

    public CompletableFuture<Result> unsetUserNode(UUID uuid, PermNode slot) {
        return writeUser(uuid, c -> {
            if (store.unsetNode(c, PermissionStore.USER, uuid.toString(), slot) == 0) {
                throw new Unchanged();
            }
        });
    }

    public CompletableFuture<Result> clearUserNodes(UUID uuid, String type, String server, String world) {
        PermNode ctx = new PermNode("x", true, server, world, 0);
        return writeUser(uuid, c -> {
            User u = store.loadUser(c, uuid).orElseThrow(NoUser::new);
            int removed = 0;
            for (PermNode n : u.nodes()) {
                if (n.key().startsWith(type) && n.server().equals(ctx.server()) && n.world().equals(ctx.world())) {
                    removed += store.unsetNode(c, PermissionStore.USER, uuid.toString(), n);
                }
            }
            if (removed == 0) {
                throw new Unchanged();
            }
        });
    }

    /**
     * Makes {@code group} the player's only group in this context (keeps temporary and other-context groups), like
     * LuckPerms' "parent set".
     */
    public CompletableFuture<Result> setOnlyGroup(UUID uuid, String group, String server, String world) {
        String g = group.toLowerCase(Locale.ROOT);
        if (groups.get(g) == null) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        PermNode parent = PermNode.parent(g).withContext(server, world);
        return writeUser(uuid, c -> {
            User u = store.loadUser(c, uuid).orElseThrow(NoUser::new);
            for (PermNode n : u.nodes()) {
                if (n.isGroup() && !n.isTemporary() && n.server().equals(parent.server()) && n.world().equals(parent.world())) {
                    store.unsetNode(c, PermissionStore.USER, uuid.toString(), n);
                }
            }
            store.setNode(c, PermissionStore.USER, uuid.toString(), parent);
            store.saveUser(c, u.withPrimaryGroup(g));
        });
    }

    public CompletableFuture<Result> setPrimaryGroup(UUID uuid, String group) {
        String g = group.toLowerCase(Locale.ROOT);
        if (groups.get(g) == null) {
            return CompletableFuture.completedFuture(Result.NO_GROUP);
        }
        return writeUser(uuid, c -> {
            User u = store.loadUser(c, uuid).orElseThrow(NoUser::new);
            store.saveUser(c, u.withPrimaryGroup(g));
        });
    }

    /** Moves the player one group up (or down) the track. Completes with the new group in {@code out[0]}. */
    public CompletableFuture<Result> promote(UUID uuid, String trackName, boolean up, String server, String world,
                                             String[] out) {
        Optional<Track> t = track(trackName);
        if (t.isEmpty()) {
            return CompletableFuture.completedFuture(Result.NO_TRACK);
        }
        List<String> list = t.get().groups();
        if (list.isEmpty()) {
            return CompletableFuture.completedFuture(Result.END_OF_TRACK);
        }
        PermNode ctx = new PermNode("x", true, server, world, 0);
        return writeUser(uuid, c -> {
            User u = store.loadUser(c, uuid).orElseThrow(NoUser::new);
            int at = -1;
            PermNode current = null;
            for (PermNode n : u.nodes()) {
                if (n.isGroup() && n.value() && n.server().equals(ctx.server()) && n.world().equals(ctx.world())) {
                    int i = list.indexOf(n.groupName());
                    if (i > at) {
                        at = i;
                        current = n;
                    }
                }
            }
            if (at < 0) {
                if (!up) {
                    throw new Failure(Result.NOT_ON_TRACK);
                }
                // Not on the track yet: the first group (and drop the default group if that is where it starts).
                PermNode first = PermNode.parent(list.getFirst()).withContext(server, world);
                store.setNode(c, PermissionStore.USER, uuid.toString(), first);
                out[0] = list.getFirst();
                return;
            }
            int next = up ? at + 1 : at - 1;
            if (next >= list.size()) {
                throw new Failure(Result.END_OF_TRACK);
            }
            store.unsetNode(c, PermissionStore.USER, uuid.toString(), current);
            if (next < 0) {
                out[0] = null; // demoted off the track
                return;
            }
            store.setNode(c, PermissionStore.USER, uuid.toString(), PermNode.parent(list.get(next)).withContext(server, world));
            if (list.get(at).equals(u.primaryGroup())) {
                store.saveUser(c, u.withPrimaryGroup(list.get(next)));
            }
            out[0] = list.get(next);
        });
    }

    private static final class Unchanged extends RuntimeException {
        Unchanged() {
            super(null, null, false, false);
        }
    }

    private static final class NoUser extends RuntimeException {
        NoUser() {
            super(null, null, false, false);
        }
    }

    private static final class Failure extends RuntimeException {
        final Result result;

        Failure(Result result) {
            super(null, null, false, false);
            this.result = result;
        }
    }

    private CompletableFuture<Result> writeUser(UUID uuid, Write write) {
        return db.forPlayer(uuid).transactionAsync(c -> {
            if (store.loadUser(c, uuid).isEmpty()) {
                throw new NoUser();
            }
            write.run(c);
            store.logChange(c, PermissionStore.USER, uuid.toString(), instance);
            return store.loadUser(c, uuid);
        }).thenCompose(loaded -> onMain(() -> {
            replaceUser(uuid, loaded.orElse(null));
            fire(PermissionsChangeEvent.Kind.USER, uuid.toString(), false);
            return Result.OK;
        })).exceptionally(this::failed);
    }

    private void replaceUser(UUID uuid, User user) {
        Player p = Bukkit.getPlayer(uuid);
        if (p == null || user == null) {
            return; // offline players aren't cached
        }
        users.put(uuid, user);
        user.nodes().forEach(n -> storedKeys.add(n.key()));
        if (refreshKnown()) {
            applyAll();
        } else {
            apply(p);
        }
    }

    private Result failed(Throwable t) {
        Throwable cause = t;
        while ((cause instanceof java.util.concurrent.CompletionException || cause instanceof java.util.concurrent.ExecutionException
                || cause instanceof SQLException && cause.getCause() instanceof RuntimeException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof Unchanged) {
            return Result.UNCHANGED;
        }
        if (cause instanceof NoUser) {
            return Result.NO_USER;
        }
        if (cause instanceof Failure f) {
            return f.result;
        }
        plugin.getLogger().log(Level.SEVERE, "A permission change failed", t);
        return Result.FAILED;
    }

    // ---- changes: tracks ----

    public CompletableFuture<Result> createTrack(String name) {
        if (!Group.validName(name)) {
            return CompletableFuture.completedFuture(Result.INVALID_NAME);
        }
        if (tracks.containsKey(name.toLowerCase(Locale.ROOT))) {
            return CompletableFuture.completedFuture(Result.TRACK_EXISTS);
        }
        return writeTrack(new Track(name, List.of()), false);
    }

    public CompletableFuture<Result> deleteTrack(String name) {
        return track(name).map(t -> writeTrack(t, true)).orElse(CompletableFuture.completedFuture(Result.NO_TRACK));
    }

    public CompletableFuture<Result> setTrackGroups(String name, List<String> list) {
        Optional<Track> t = track(name);
        if (t.isEmpty()) {
            return CompletableFuture.completedFuture(Result.NO_TRACK);
        }
        for (String g : list) {
            if (!groups.containsKey(g.toLowerCase(Locale.ROOT))) {
                return CompletableFuture.completedFuture(Result.NO_GROUP);
            }
        }
        if (list.stream().map(s -> s.toLowerCase(Locale.ROOT)).distinct().count() != list.size()) {
            return CompletableFuture.completedFuture(Result.IN_USE);
        }
        return writeTrack(t.get().withGroups(list), false);
    }

    private CompletableFuture<Result> writeTrack(Track track, boolean delete) {
        return db.transactionAsync(c -> {
            if (delete) {
                store.deleteTrack(c, track.name());
            } else {
                store.saveTrack(c, track);
            }
            store.logChange(c, PermissionStore.TRACK, track.name(), instance);
            return null;
        }).thenCompose(v -> onMain(() -> {
            Map<String, Track> copy = new LinkedHashMap<>(tracks);
            if (delete) {
                copy.remove(track.name());
            } else {
                copy.put(track.name(), track);
            }
            tracks = Map.copyOf(copy);
            fire(PermissionsChangeEvent.Kind.TRACK, track.name(), false);
            return Result.OK;
        })).exceptionally(this::failed);
    }

    // ---- network sync ----

    /** Reads changes made by other servers and applies them. Called on a timer, off the main thread. */
    public void pollChanges() {
        // Async timer runs can overlap when the database is slow; only one poll at a time.
        if (db.isClosed() || !polling.compareAndSet(false, true)) {
            return;
        }
        try {
            poll();
        } finally {
            polling.set(false);
        }
    }

    private void poll() {
        List<PermissionStore.Change> list;
        try {
            list = db.query(c -> store.changesAfter(c, lastChange, 500));
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not read permission changes from the database: " + e.getMessage());
            return;
        }
        if (list.isEmpty()) {
            return;
        }
        lastChange = list.getLast().id();
        List<PermissionStore.Change> remote = list.stream().filter(ch -> !ch.instance().equals(instance)).toList();
        if (remote.isEmpty()) {
            return;
        }
        if (list.size() >= 500 || remote.stream().anyMatch(ch -> ch.kind() == PermissionStore.ALL)) {
            reloadEverything().thenRun(() -> onMain(() -> {
                fire(PermissionsChangeEvent.Kind.ALL, "*", true);
                return null;
            }));
            return;
        }
        Set<String> doneGroups = new HashSet<>();
        Set<String> doneUsers = new HashSet<>();
        boolean tracksChanged = false;
        for (PermissionStore.Change ch : remote) {
            switch (ch.kind()) {
                case PermissionStore.GROUP -> doneGroups.add(ch.target());
                case PermissionStore.USER -> doneUsers.add(ch.target());
                case PermissionStore.TRACK -> tracksChanged = true;
                default -> {
                }
            }
        }
        try {
            Map<String, Optional<Group>> g = new LinkedHashMap<>();
            for (String name : doneGroups) {
                g.put(name, db.query(c -> store.loadGroup(c, name)));
            }
            Map<String, Track> t = tracksChanged ? db.query(store::loadTracks) : null;
            Map<UUID, Optional<User>> u = new LinkedHashMap<>();
            for (String id : doneUsers) {
                UUID uuid = UUID.fromString(id);
                if (users.containsKey(uuid)) {
                    u.put(uuid, db.forPlayer(uuid).queryAsync(c -> store.loadUser(c, uuid)).get(10, TimeUnit.SECONDS));
                }
            }
            onMain(() -> {
                g.forEach((name, group) -> {
                    replaceGroup(name, group.orElse(null));
                    fire(PermissionsChangeEvent.Kind.GROUP, name, true);
                });
                if (t != null) {
                    tracks = Map.copyOf(t);
                    fire(PermissionsChangeEvent.Kind.TRACK, "*", true);
                }
                u.forEach((uuid, user) -> {
                    replaceUser(uuid, user.orElse(null));
                    fire(PermissionsChangeEvent.Kind.USER, uuid.toString(), true);
                });
                return null;
            });
        } catch (Exception e) {
            plugin.getLogger().warning("Could not apply permission changes from another server: " + e);
        }
    }

    /** Reloads groups, tracks and every online player's data from the database, then re-applies. */
    public CompletableFuture<Void> reloadEverything() {
        List<UUID> online = new ArrayList<>(users.keySet());
        return db.queryAsync(c -> new Object[]{store.loadGroups(c), store.loadTracks(c), store.allKeys(c)})
                .thenCompose(loaded -> {
                    List<CompletableFuture<Optional<User>>> reads = new ArrayList<>();
                    for (UUID uuid : online) {
                        reads.add(db.forPlayer(uuid).queryAsync(c -> store.loadUser(c, uuid)));
                    }
                    return CompletableFuture.allOf(reads.toArray(CompletableFuture[]::new)).thenCompose(v -> onMain(() -> {
                        @SuppressWarnings("unchecked") Map<String, Group> g = (Map<String, Group>) loaded[0];
                        @SuppressWarnings("unchecked") Map<String, Track> t = (Map<String, Track>) loaded[1];
                        @SuppressWarnings("unchecked") List<String> keys = (List<String>) loaded[2];
                        groups = Map.copyOf(g);
                        tracks = Map.copyOf(t);
                        storedKeys.addAll(keys);
                        for (int i = 0; i < online.size(); i++) {
                            Optional<User> u = reads.get(i).join();
                            if (u.isPresent() && Bukkit.getPlayer(online.get(i)) != null) {
                                users.put(online.get(i), u.get());
                            }
                        }
                        refreshKnown();
                        applyAll();
                        return null;
                    }));
                });
    }

    /** Everything stored, for exports and the backup taken before an import. */
    public CompletableFuture<dev.nexus.permissions.io.Snapshot> snapshot() {
        return db.queryAsync(c -> {
            dev.nexus.permissions.io.Snapshot s = new dev.nexus.permissions.io.Snapshot();
            s.groups.putAll(store.loadGroups(c));
            for (User u : store.loadUsers(c)) {
                s.users.put(u.uuid(), u);
            }
            s.tracks.putAll(store.loadTracks(c));
            return s;
        });
    }

    /**
     * Writes an imported snapshot in one transaction. Groups, users and tracks in the snapshot replace the stored ones
     * with the same name (all their nodes); anything not in the snapshot is kept. Then every server reloads.
     */
    public CompletableFuture<Void> importSnapshot(dev.nexus.permissions.io.Snapshot s) {
        return db.transactionAsync(c -> {
            for (Group g : s.groups.values()) {
                store.saveGroup(c, g);
                store.replaceNodes(c, PermissionStore.GROUP, g.name(), g.nodes());
            }
            for (Track t : s.tracks.values()) {
                store.saveTrack(c, t);
            }
            for (User u : s.users.values()) {
                store.saveUser(c, u);
                store.replaceNodes(c, PermissionStore.USER, u.uuid().toString(), u.nodes());
            }
            store.logChange(c, PermissionStore.ALL, "*", instance);
            return null;
        }).thenCompose(v -> reloadEverything()).thenCompose(v -> onMain(() -> {
            fire(PermissionsChangeEvent.Kind.ALL, "*", false);
            return null;
        }));
    }

    /** Deletes expired nodes from the database (every few minutes). */
    public void purgeExpired() {
        db.runAsync(c -> {
            List<String> holders = store.purgeExpired(c, System.currentTimeMillis());
            store.purgeChanges(c, System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1));
            if (!holders.isEmpty()) {
                plugin.getLogger().fine("Removed expired nodes of " + holders);
            }
        });
    }

    // ---- helpers ----

    private <T> CompletableFuture<T> onMain(java.util.function.Supplier<T> work) {
        if (Bukkit.isPrimaryThread()) {
            return CompletableFuture.completedFuture(work.get());
        }
        CompletableFuture<T> out = new CompletableFuture<>();
        Plugin p = plugin;
        if (!p.isEnabled()) {
            out.completeExceptionally(new IllegalStateException("NexusPermissions is disabled"));
            return out;
        }
        Bukkit.getScheduler().runTask(p, () -> {
            try {
                out.complete(work.get());
            } catch (RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }

    private void fire(PermissionsChangeEvent.Kind kind, String target, boolean remote) {
        Bukkit.getPluginManager().callEvent(new PermissionsChangeEvent(kind, target, remote));
    }

    /** Removes every attachment (plugin disable). */
    public void shutdown() {
        attachments.forEach((uuid, a) -> {
            try {
                a.remove();
            } catch (IllegalArgumentException ignored) {
                // gone already
            }
        });
        attachments.clear();
        results.clear();
    }
}
