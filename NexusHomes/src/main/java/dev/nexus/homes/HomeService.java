package dev.nexus.homes;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.SlotPurchases;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Home logic. All methods that change homes run on the main thread against an in-memory cache and persist
 * asynchronously. Homes of online players are loaded on join; other players' homes load on demand.
 */
public final class HomeService implements Listener {

    public static final String COOLDOWN_KEY = "homes:teleport";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final HomeRepository repository;
    private final Map<UUID, Map<String, Home>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, Long> offlineLoaded = new ConcurrentHashMap<>();
    /** Homes shared with each online player (Stage 5), read from the database on join and after changes. */
    private final Map<UUID, List<Home>> sharedWith = new ConcurrentHashMap<>();
    private volatile SlotPurchases slots;
    private volatile HomeSettings settings;
    private volatile MessageBundle messages;

    public HomeService(Plugin plugin, NexusAPI nexus, HomeRepository repository, HomeSettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
        this.settings = settings;
        this.messages = messages;
    }

    public void update(HomeSettings settings, MessageBundle messages) {
        this.settings = settings;
        this.messages = messages;
    }

    public HomeSettings settings() {
        return settings;
    }

    // ---- loading ----

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer().getUniqueId());
        if (slots != null) {
            slots.load(event.getPlayer().getUniqueId());
        }
        offlineLoaded.remove(event.getPlayer().getUniqueId());
        loadShared(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cache.remove(event.getPlayer().getUniqueId());
        if (slots != null) {
            slots.forget(event.getPlayer().getUniqueId());
        }
        sharedWith.remove(event.getPlayer().getUniqueId());
    }

    // ---- shared homes (Stage 5) ----

    /** (Re)reads the homes shared with a player. Completes on the main thread. */
    public CompletableFuture<List<Home>> loadShared(UUID player) {
        CompletableFuture<List<Home>> result = new CompletableFuture<>();
        repository.sharedWith(player).whenComplete((list, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load shared homes: " + error);
                result.complete(List.of());
                return;
            }
            if (plugin.getServer().getPlayer(player) != null) {
                sharedWith.put(player, List.copyOf(list));
            }
            result.complete(list);
        }));
        return result;
    }

    /** Homes shared with a player (empty until loaded). */
    public List<Home> shared(UUID player) {
        return sharedWith.getOrDefault(player, List.of());
    }

    /** A home shared with {@code player}, by owner name and home name. */
    public Optional<Home> sharedHome(UUID player, String ownerName, String home) {
        return shared(player).stream().filter(h -> h.key().equals(Home.key(home))).filter(h -> {
            String name = plugin.getServer().getOfflinePlayer(h.owner()).getName();
            return name != null && name.equalsIgnoreCase(ownerName);
        }).findFirst();
    }

    public CompletableFuture<List<UUID>> sharesOf(UUID owner, String home) {
        return repository.sharesOf(owner, home);
    }

    /** Shares or unshares a home; refreshes the other player's list when they are online. */
    public CompletableFuture<Boolean> share(UUID owner, String home, UUID player, boolean share) {
        CompletableFuture<Integer> write = share ? repository.share(owner, home, player) : repository.unshare(owner, home, player);
        return write.thenCompose(n -> loadShared(player).thenApply(list -> n > 0));
    }

    /** Loads (or returns the cached) homes of any player. Completes on the main thread. */
    public CompletableFuture<Map<String, Home>> load(UUID owner) {
        Map<String, Home> cached = cache.get(owner);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        CompletableFuture<Map<String, Home>> result = new CompletableFuture<>();
        repository.load(owner).whenComplete((list, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                result.completeExceptionally(error);
                return;
            }
            Map<String, Home> map = cache.computeIfAbsent(owner, k -> Collections.synchronizedMap(new LinkedHashMap<>()));
            for (Home home : list) {
                map.putIfAbsent(home.key(), home);
            }
            if (plugin.getServer().getPlayer(owner) == null) {
                offlineLoaded.put(owner, System.currentTimeMillis());
            }
            result.complete(map);
        }));
        return result;
    }

    /** Forgets the cached homes of a player (after an import) and reloads them when the player is online. */
    public void invalidate(UUID owner) {
        cache.remove(owner);
        offlineLoaded.remove(owner);
        if (plugin.getServer().getPlayer(owner) != null) {
            load(owner);
        }
    }

    /** Drops cached homes of offline players that were loaded more than 10 minutes ago. */
    public void purgeOffline() {
        long cutoff = System.currentTimeMillis() - 600_000;
        offlineLoaded.entrySet().removeIf(e -> {
            if (e.getValue() < cutoff && plugin.getServer().getPlayer(e.getKey()) == null) {
                cache.remove(e.getKey());
                return true;
            }
            return false;
        });
    }

    public boolean isLoaded(UUID owner) {
        return cache.containsKey(owner);
    }

    /** Homes of a loaded player, oldest first (empty when not loaded). */
    public List<Home> homes(UUID owner) {
        Map<String, Home> map = cache.get(owner);
        if (map == null) {
            return List.of();
        }
        synchronized (map) {
            return new ArrayList<>(map.values());
        }
    }

    public Optional<Home> home(UUID owner, String name) {
        Map<String, Home> map = cache.get(owner);
        return map == null || name == null ? Optional.empty() : Optional.ofNullable(map.get(Home.key(name)));
    }

    public int limit(Player player) {
        int base = nexus.permissions().getLimit(player, "nexushomes.limit.", "nexushomes-limit", settings.defaultLimit());
        if (base == PermissionService.UNLIMITED) {
            return base;
        }
        return base + (slots == null ? 0 : slots.bought(player.getUniqueId()));
    }

    /** Lets players buy extra home slots (prices in config.yml slots.prices). */
    public void attachSlots(SlotPurchases slots) {
        this.slots = slots;
    }

    public SlotPurchases slots() {
        return slots;
    }

    /** What the next bought slot costs, or -1 when nothing is left to buy. */
    public double nextSlotPrice(Player player) {
        return slots == null ? -1 : settings.slotPrices().next(slots.bought(player.getUniqueId()));
    }

    /**
     * Buys the next home slot and tells the player what happened. Completes on the main thread.
     */
    public CompletableFuture<SlotPurchases.Result> buySlot(Player player) {
        if (slots == null) {
            return CompletableFuture.completedFuture(SlotPurchases.Result.ERROR);
        }
        double price = nextSlotPrice(player);
        CompletableFuture<SlotPurchases.Result> done = new CompletableFuture<>();
        slots.buy(player, price, settings.slotPrices().max()).whenComplete((result, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    SlotPurchases.Result r = error != null ? SlotPurchases.Result.ERROR : result;
                    Placeholders ph = Placeholders.create().add("price", nexus.economy().format(Math.max(0, price)))
                            .add("limit", limitText(player)).add("bought", slots.bought(player.getUniqueId()))
                            .add("max", settings.slotPrices().max());
                    switch (r) {
                        case BOUGHT -> {
                            messages.send(player, "slot.bought", ph);
                            nexus.sounds().play(player, "success");
                        }
                        case MAX_REACHED -> messages.send(player, "slot.max", ph);
                        case NOT_ENOUGH_MONEY -> messages.send(player, "slot.cannot-afford", ph);
                        case ECONOMY_UNAVAILABLE -> nexus.coreMessages().send(player, "general.economy-unavailable");
                        default -> messages.send(player, "slot.error", ph);
                    }
                    if (r != SlotPurchases.Result.BOUGHT && r != SlotPurchases.Result.ECONOMY_UNAVAILABLE) {
                        nexus.sounds().play(player, "error");
                    }
                    done.complete(r);
                }));
        return done;
    }

    public String limitText(Player player) {
        int limit = limit(player);
        return limit == PermissionService.UNLIMITED ? messages.file().getString("unlimited", "∞") : String.valueOf(limit);
    }

    // ---- changes (main thread) ----

    /**
     * Sets or moves a home.
     *
     * @param limitFor the player whose limit applies, or null to ignore limits (admin action)
     */
    public HomeResult set(UUID owner, String name, Location location, Player limitFor) {
        Map<String, Home> map = cache.get(owner);
        if (map == null) {
            return HomeResult.NOT_LOADED;
        }
        if (!settings.isValidName(name)) {
            return HomeResult.INVALID_NAME;
        }
        if (settings.isWorldDisabled(location.getWorld().getName())
                && (limitFor == null || !limitFor.hasPermission("nexushomes.bypass.disabled-worlds"))) {
            return HomeResult.WORLD_DISABLED;
        }
        Home existing = map.get(Home.key(name));
        if (existing != null) {
            if (!settings.allowOverwrite()) {
                return HomeResult.ALREADY_EXISTS;
            }
            if (!withinWorldLimit(map, location, existing, limitFor)) {
                return HomeResult.WORLD_LIMIT_REACHED;
            }
            Home moved = existing.withLocation(StoredLocation.of(location));
            map.put(moved.key(), moved);
            repository.save(moved);
            return HomeResult.MOVED;
        }
        if (limitFor != null && map.size() >= limit(limitFor)) {
            return HomeResult.LIMIT_REACHED;
        }
        if (!withinWorldLimit(map, location, null, limitFor)) {
            return HomeResult.WORLD_LIMIT_REACHED;
        }
        Home home = new Home(owner, name, StoredLocation.of(location), settings.defaultIcon(), System.currentTimeMillis());
        map.put(home.key(), home);
        repository.save(home);
        return HomeResult.CREATED;
    }

    /**
     * Checks homes.world-limits for the target world. A home that is moved (ignored) does not count against
     * its own limit. Null player means an admin action without limits.
     */
    private boolean withinWorldLimit(Map<String, Home> map, Location location, Home ignored, Player limitFor) {
        if (limitFor == null || limitFor.hasPermission("nexushomes.bypass.world-limits")) {
            return true;
        }
        String world = location.getWorld().getName();
        int limit = settings.worldLimit(world);
        if (limit < 0) {
            return true;
        }
        long inWorld = map.values().stream()
                .filter(h -> h != ignored && h.location().world().equalsIgnoreCase(world))
                .count();
        return inWorld < limit;
    }

    /** Moves an existing home to a new location. */
    public HomeResult relocate(UUID owner, String name, Location location, Player actor) {
        Optional<Home> home = home(owner, name);
        if (home.isEmpty()) {
            return HomeResult.NOT_FOUND;
        }
        if (settings.isWorldDisabled(location.getWorld().getName())
                && (actor == null || !actor.hasPermission("nexushomes.bypass.disabled-worlds"))) {
            return HomeResult.WORLD_DISABLED;
        }
        if (!withinWorldLimit(cache.get(owner), location, home.get(), actor)) {
            return HomeResult.WORLD_LIMIT_REACHED;
        }
        Home moved = home.get().withLocation(StoredLocation.of(location));
        cache.get(owner).put(moved.key(), moved);
        repository.save(moved);
        return HomeResult.MOVED;
    }

    public HomeResult delete(UUID owner, String name) {
        Map<String, Home> map = cache.get(owner);
        if (map == null) {
            return HomeResult.NOT_LOADED;
        }
        Home removed = map.remove(Home.key(name));
        if (removed == null) {
            return HomeResult.NOT_FOUND;
        }
        repository.delete(owner, removed.name());
        sharedWith.replaceAll((k, v) -> v.stream().filter(h -> !(h.owner().equals(owner) && h.key().equals(removed.key()))).toList());
        return HomeResult.DELETED;
    }

    public HomeResult rename(UUID owner, String oldName, String newName) {
        Map<String, Home> map = cache.get(owner);
        if (map == null) {
            return HomeResult.NOT_LOADED;
        }
        Home home = map.get(Home.key(oldName));
        if (home == null) {
            return HomeResult.NOT_FOUND;
        }
        if (!settings.isValidName(newName)) {
            return HomeResult.INVALID_NAME;
        }
        if (!Home.key(oldName).equals(Home.key(newName)) && map.containsKey(Home.key(newName))) {
            return HomeResult.ALREADY_EXISTS;
        }
        synchronized (map) {
            // Keep the original order: rebuild the map with the renamed entry in place.
            List<Home> ordered = new ArrayList<>(map.values());
            map.clear();
            for (Home h : ordered) {
                Home put = h.key().equals(home.key()) ? h.withName(newName) : h;
                map.put(put.key(), put);
            }
        }
        repository.rename(owner, home.name(), newName);
        sharedWith.replaceAll((k, v) -> v.stream().map(h -> h.owner().equals(owner) && h.key().equals(home.key())
                ? h.withName(newName) : h).toList());
        return HomeResult.RENAMED;
    }

    public HomeResult setIcon(UUID owner, String name, Material icon) {
        Optional<Home> home = home(owner, name);
        if (home.isEmpty()) {
            return HomeResult.NOT_FOUND;
        }
        Home updated = home.get().withIcon(icon);
        cache.get(owner).put(updated.key(), updated);
        repository.save(updated);
        return HomeResult.ICON_CHANGED;
    }

    // ---- teleport ----

    /** What /home costs this player (0 for free, bypass, or a server without an economy). */
    public double teleportPrice(Player player) {
        if (player.hasPermission("nexushomes.bypass.cost") || !nexus.economy().isAvailable()) {
            return 0;
        }
        return settings.teleportCost();
    }

    /** Teleports a player to a home with warm-up and cooldown; sends all messages. */
    public CompletableFuture<TeleportResult> teleport(Player player, Home home) {
        if (settings.isBlockedFrom(player.getWorld().getName())
                && !player.hasPermission("nexushomes.bypass.blocked-worlds")) {
            messages.send(player, "error.teleport-blocked", Placeholders.of("world", player.getWorld().getName()));
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        long remaining = nexus.cooldowns().remaining(player.getUniqueId(), COOLDOWN_KEY);
        if (remaining > 0 && !player.hasPermission("nexushomes.bypass.cooldown")) {
            nexus.coreMessages().send(player, "general.on-cooldown",
                    Placeholders.of("time", nexus.time().formatMillis(remaining)));
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        Location target = home.location().toLocation();
        if (target == null) {
            messages.send(player, "error.world-missing", Placeholders.of("home", home.name(), "world", home.location().world()));
            return CompletableFuture.completedFuture(TeleportResult.FAILED);
        }
        double price = teleportPrice(player);
        if (price > 0 && !nexus.economy().has(player, price)) {
            messages.send(player, "error.cannot-afford", Placeholders.of("home", home.name(), "price", nexus.economy().format(price)));
            nexus.sounds().play(player, "error");
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        TeleportRequest defaults = nexus.teleports().defaults();
        int delay = player.hasPermission("nexushomes.bypass.delay") ? 0
                : settings.teleportDelay() >= 0 ? settings.teleportDelay() : defaults.delaySeconds();
        TeleportRequest request = new TeleportRequest(delay, settings.cancelOnMove(), settings.cancelOnDamage(),
                settings.checkSafe(), defaults.bypassPermission(), "home");
        return nexus.teleports().teleport(player, target, request).thenApply(result -> {
            if (result == TeleportResult.SUCCESS) {
                // Charged after arriving, so a cancelled warm-up costs nothing.
                if (price > 0) {
                    EconomyResult paid = nexus.economy().withdraw(player, price);
                    if (paid.success()) {
                        messages.send(player, "home.paid", Placeholders.of("home", home.name(), "price", nexus.economy().format(price)));
                    }
                }
                messages.send(player, "home.teleported", Placeholders.of("home", home.name()));
                if (settings.cooldownSeconds() > 0) {
                    nexus.cooldowns().set(player.getUniqueId(), COOLDOWN_KEY, settings.cooldownSeconds() * 1000L);
                }
            }
            return result;
        });
    }

    /** Sends the message for a result, with standard placeholders. */
    public void report(Player player, HomeResult result, String name, String extra) {
        Placeholders ph = Placeholders.create().add("home", name == null ? "" : name)
                .add("limit", limitText(player))
                .add("value", extra == null ? "" : extra);
        if (player != null) {
            String world = player.getWorld().getName();
            ph.add("world", world).add("world_limit", String.valueOf(Math.max(0, settings.worldLimit(world))));
        }
        messages.send(player, result.messageKey(), ph);
    }
}
