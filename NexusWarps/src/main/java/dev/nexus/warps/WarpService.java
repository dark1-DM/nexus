package dev.nexus.warps;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Warp logic. All warps are cached in memory (loaded on enable); changes run on the main thread and are
 * persisted asynchronously.
 */
public final class WarpService {

    public static final String COOLDOWN_KEY = "warps:teleport";

    private final NexusAPI nexus;
    private final WarpRepository repository;
    private final Map<String, Warp> warps = Collections.synchronizedMap(new LinkedHashMap<>());
    private volatile dev.nexus.core.economy.SlotPurchases slots;
    private volatile WarpSettings settings;
    private volatile MessageBundle messages;

    public WarpService(NexusAPI nexus, WarpRepository repository, WarpSettings settings, MessageBundle messages) {
        this.nexus = nexus;
        this.repository = repository;
        this.settings = settings;
        this.messages = messages;
    }

    public void load(List<Warp> all) {
        synchronized (warps) {
            warps.clear();
            all.forEach(w -> warps.put(w.key(), w));
        }
    }

    public void update(WarpSettings settings, MessageBundle messages) {
        this.settings = settings;
        this.messages = messages;
    }

    public WarpSettings settings() {
        return settings;
    }

    // ---- queries ----

    public List<Warp> all() {
        synchronized (warps) {
            return new ArrayList<>(warps.values());
        }
    }

    public Optional<Warp> get(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(warps.get(Warp.key(name)));
    }

    public List<Warp> owned(UUID owner) {
        return all().stream().filter(w -> w.isOwnedBy(owner)).toList();
    }

    /** The permission node a server warp needs, or null when anyone may use it. */
    public String requiredPermission(Warp warp) {
        if (!warp.isServerWarp()) {
            return null;
        }
        if (warp.permission() != null && !warp.permission().isBlank()) {
            return warp.permission();
        }
        return settings.perWarpPermissions() ? "nexuswarps.warp." + warp.key() : null;
    }

    /** Whether the sender may see and teleport to the warp. */
    public boolean canUse(CommandSender sender, Warp warp) {
        WarpCategory category = settings.categoryOf(warp);
        if (category != null && !category.permission().isBlank() && !sender.hasPermission(category.permission())
                && !nexus.permissions().has(sender, "nexuswarps.admin.server")) {
            return false;
        }
        if (warp.isServerWarp()) {
            String node = requiredPermission(warp);
            return node == null || sender.hasPermission(node) || nexus.permissions().has(sender, "nexuswarps.admin.server");
        }
        if (warp.isPublic()) {
            return true;
        }
        return sender instanceof Player p && warp.isOwnedBy(p.getUniqueId())
                || nexus.permissions().has(sender, "nexuswarps.admin.others");
    }

    /** Whether the sender may edit or delete the warp. */
    public boolean canManage(CommandSender sender, Warp warp) {
        if (warp.isServerWarp()) {
            return nexus.permissions().has(sender, "nexuswarps.admin.server");
        }
        if (sender instanceof Player p && warp.isOwnedBy(p.getUniqueId())) {
            return true;
        }
        return nexus.permissions().has(sender, "nexuswarps.admin.manage");
    }

    public List<Warp> visible(CommandSender viewer, WarpFilter filter, WarpSort sort) {
        return visible(viewer, filter, sort, null);
    }

    /** Warps the viewer can use, filtered and sorted; {@code category} null = every category. */
    public List<Warp> visible(CommandSender viewer, WarpFilter filter, WarpSort sort, String category) {
        UUID self = viewer instanceof Player p ? p.getUniqueId() : null;
        return all().stream()
                .filter(w -> canUse(viewer, w))
                .filter(w -> category == null || settings.categoryOf(w).id().equals(category))
                .filter(w -> switch (filter) {
                    case ALL -> true;
                    case SERVER -> w.isServerWarp();
                    case PLAYER -> !w.isServerWarp();
                    case MINE -> self != null && w.isOwnedBy(self);
                })
                .sorted(sort.comparator())
                .toList();
    }

    public int limit(Player player) {
        int base = nexus.permissions().getLimit(player, "nexuswarps.limit.", "nexuswarps-limit", settings.defaultPlayerLimit());
        if (base == PermissionService.UNLIMITED) {
            return base;
        }
        return base + (slots == null ? 0 : slots.bought(player.getUniqueId()));
    }

    /** Lets players buy extra player-warp slots (player-warps.slots.prices). */
    public void attachSlots(dev.nexus.core.economy.SlotPurchases slots) {
        this.slots = slots;
    }

    public dev.nexus.core.economy.SlotPurchases slots() {
        return slots;
    }

    /** What the next bought slot costs, or -1 when nothing is left to buy. */
    public double nextSlotPrice(Player player) {
        return slots == null ? -1 : settings.slotPrices().next(slots.bought(player.getUniqueId()));
    }

    /** Buys the next player-warp slot and tells the player what happened. Completes on the main thread. */
    public CompletableFuture<dev.nexus.core.economy.SlotPurchases.Result> buySlot(Player player) {
        if (slots == null) {
            return CompletableFuture.completedFuture(dev.nexus.core.economy.SlotPurchases.Result.ERROR);
        }
        double price = nextSlotPrice(player);
        CompletableFuture<dev.nexus.core.economy.SlotPurchases.Result> done = new CompletableFuture<>();
        slots.buy(player, price, settings.slotPrices().max()).whenComplete((result, error) ->
                org.bukkit.Bukkit.getScheduler().runTask(nexus.plugin(), () -> {
                    var r = error != null ? dev.nexus.core.economy.SlotPurchases.Result.ERROR : result;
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
                    if (r != dev.nexus.core.economy.SlotPurchases.Result.BOUGHT
                            && r != dev.nexus.core.economy.SlotPurchases.Result.ECONOMY_UNAVAILABLE) {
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
     * Creates a warp.
     *
     * @param serverWarp true for a server warp (caller must have checked nexuswarps.admin.server)
     */
    public WarpResult create(Player creator, String name, Location location, boolean serverWarp) {
        if (!settings.isValidName(name)) {
            return WarpResult.INVALID_NAME;
        }
        if (warps.containsKey(Warp.key(name))) {
            return WarpResult.ALREADY_EXISTS;
        }
        if (!serverWarp) {
            if (!settings.playerWarpsEnabled()) {
                return WarpResult.PLAYER_WARPS_DISABLED;
            }
            if (settings.isWorldDisabled(location.getWorld().getName())
                    && !creator.hasPermission("nexuswarps.bypass.disabled-worlds")) {
                return WarpResult.WORLD_DISABLED;
            }
            if (owned(creator.getUniqueId()).size() >= limit(creator)) {
                return WarpResult.LIMIT_REACHED;
            }
            double cost = settings.createCost();
            // Without an economy there is nothing to charge with, so creating stays free.
            if (cost > 0 && nexus.economy().isAvailable() && !creator.hasPermission("nexuswarps.bypass.cost")) {
                EconomyResult paid = nexus.economy().withdraw(creator, cost);
                if (!paid.success()) {
                    return WarpResult.NOT_ENOUGH_MONEY;
                }
            }
        }
        Warp warp = new Warp(name, serverWarp ? null : creator.getUniqueId(), serverWarp ? null : creator.getName(),
                StoredLocation.of(location), serverWarp ? settings.defaultServerIcon() : settings.defaultIcon(), "",
                serverWarp || settings.newWarpsPublic(), null, 0, System.currentTimeMillis(), settings.defaultCategory(), 0);
        warps.put(warp.key(), warp);
        repository.save(warp);
        return WarpResult.CREATED;
    }

    /**
     * Adds imported server warps (main thread). Existing names are skipped, or with {@code overwrite} moved to
     * the imported location. Returns {imported, existing, invalid name}.
     */
    public int[] importWarps(List<dev.nexus.warps.importer.EssentialsWarpsImporter.Entry> entries, boolean overwrite) {
        int imported = 0;
        int existing = 0;
        int invalid = 0;
        for (var e : entries) {
            if (!settings.isValidName(e.name())) {
                invalid++;
                continue;
            }
            Warp current = warps.get(Warp.key(e.name()));
            if (current != null && !overwrite) {
                existing++;
                continue;
            }
            Warp warp = current != null ? current.withLocation(e.location())
                    : new Warp(e.name(), null, null, e.location(), settings.defaultServerIcon(), "", true,
                    e.permission(), 0, System.currentTimeMillis(), settings.defaultCategory(), 0);
            warps.put(warp.key(), warp);
            repository.save(warp);
            imported++;
        }
        return new int[]{imported, existing, invalid};
    }

    /** A warp the actor can see; warps they can't use are treated as non-existent so they stay hidden. */
    public Optional<Warp> visibleTo(CommandSender actor, String name) {
        return get(name).filter(w -> canUse(actor, w));
    }

    private WarpResult modify(CommandSender actor, String name, java.util.function.UnaryOperator<Warp> change, WarpResult ok) {
        Optional<Warp> warp = visibleTo(actor, name);
        if (warp.isEmpty()) {
            return WarpResult.NOT_FOUND;
        }
        if (!canManage(actor, warp.get())) {
            return WarpResult.NOT_ALLOWED;
        }
        Warp updated = change.apply(warp.get());
        warps.put(updated.key(), updated);
        repository.save(updated);
        return ok;
    }

    public WarpResult relocate(CommandSender actor, String name, Location location) {
        Optional<Warp> warp = get(name);
        if (warp.isPresent() && !warp.get().isServerWarp() && settings.isWorldDisabled(location.getWorld().getName())
                && !actor.hasPermission("nexuswarps.bypass.disabled-worlds")) {
            return WarpResult.WORLD_DISABLED;
        }
        return modify(actor, name, w -> w.withLocation(StoredLocation.of(location)), WarpResult.MOVED);
    }

    public WarpResult setIcon(CommandSender actor, String name, Material icon) {
        return modify(actor, name, w -> w.withIcon(icon), WarpResult.ICON_CHANGED);
    }

    public WarpResult setDescription(CommandSender actor, String name, String description) {
        String text = description == null ? "" : description.strip();
        if (text.length() > settings.maxDescriptionLength()) {
            return WarpResult.DESCRIPTION_TOO_LONG;
        }
        return modify(actor, name, w -> w.withDescription(text), WarpResult.DESCRIPTION_CHANGED);
    }

    public WarpResult setPublic(CommandSender actor, String name, boolean isPublic) {
        Optional<Warp> warp = get(name);
        if (warp.isPresent() && warp.get().isServerWarp()) {
            return WarpResult.NOT_ALLOWED;
        }
        return modify(actor, name, w -> w.withPublic(isPublic), isPublic ? WarpResult.MADE_PUBLIC : WarpResult.MADE_PRIVATE);
    }

    public WarpResult setPermission(CommandSender actor, String name, String permission) {
        Optional<Warp> warp = get(name);
        if (warp.isPresent() && !warp.get().isServerWarp()) {
            return WarpResult.NOT_A_SERVER_WARP;
        }
        String node = permission == null || permission.isBlank() || permission.equalsIgnoreCase("none") ? null : permission;
        return modify(actor, name, w -> w.withPermission(node), WarpResult.PERMISSION_CHANGED);
    }

    /** Categories the viewer can see (those with a permission they lack are hidden). */
    public List<WarpCategory> categories(CommandSender viewer) {
        return settings.categories().values().stream()
                .filter(c -> c.permission().isBlank() || viewer.hasPermission(c.permission())
                        || nexus.permissions().has(viewer, "nexuswarps.admin.server"))
                .toList();
    }

    /** Categories the actor may put this warp in. */
    public List<WarpCategory> assignable(CommandSender actor) {
        boolean staff = nexus.permissions().has(actor, "nexuswarps.admin.server");
        return categories(actor).stream().filter(c -> staff || !c.staffOnly()).toList();
    }

    public WarpResult setCategory(CommandSender actor, String name, String categoryId) {
        WarpCategory category = settings.categories().get(categoryId == null ? "" : categoryId.toLowerCase(Locale.ROOT));
        if (category == null) {
            return WarpResult.UNKNOWN_CATEGORY;
        }
        if (!assignable(actor).contains(category)) {
            return WarpResult.NOT_ALLOWED;
        }
        return modify(actor, name, w -> w.withCategory(category.id()), WarpResult.CATEGORY_CHANGED);
    }

    /**
     * Sets the price of one visit. Server warps: admins only. Player warps: the owner, up to
     * {@code player-warps.max-visit-cost} (admins have no limit); the owner receives the money.
     */
    public WarpResult setCost(CommandSender actor, String name, double cost) {
        if (Double.isNaN(cost) || Double.isInfinite(cost) || cost < 0) {
            return WarpResult.INVALID_COST;
        }
        Optional<Warp> warp = visibleTo(actor, name);
        if (warp.isPresent() && !warp.get().isServerWarp() && cost > settings.maxVisitCost()
                && !nexus.permissions().has(actor, "nexuswarps.admin.manage")) {
            return WarpResult.COST_TOO_HIGH;
        }
        double rounded = Math.round(cost * 100.0) / 100.0;
        return modify(actor, name, w -> w.withCost(rounded), WarpResult.COST_CHANGED);
    }

    /** What the player pays to use this warp: its own price, or the global teleport.cost. 0 for owners and bypass. */
    public double priceFor(Player player, Warp warp) {
        if (warp.isOwnedBy(player.getUniqueId()) || player.hasPermission("nexuswarps.bypass.cost")) {
            return 0;
        }
        if (warp.cost() > 0) {
            return warp.cost();
        }
        // The default price only applies where there is an economy to pay it with.
        return nexus.economy().isAvailable() ? settings.teleportCost() : 0;
    }

    public WarpResult rename(CommandSender actor, String oldName, String newName) {
        Optional<Warp> warp = visibleTo(actor, oldName);
        if (warp.isEmpty()) {
            return WarpResult.NOT_FOUND;
        }
        if (!canManage(actor, warp.get())) {
            return WarpResult.NOT_ALLOWED;
        }
        if (!settings.isValidName(newName)) {
            return WarpResult.INVALID_NAME;
        }
        if (!Warp.key(oldName).equals(Warp.key(newName)) && warps.containsKey(Warp.key(newName))) {
            return WarpResult.ALREADY_EXISTS;
        }
        synchronized (warps) {
            List<Warp> ordered = new ArrayList<>(warps.values());
            warps.clear();
            for (Warp w : ordered) {
                Warp put = w.key().equals(warp.get().key()) ? w.withName(newName) : w;
                warps.put(put.key(), put);
            }
        }
        repository.rename(warp.get().name(), newName);
        if (ratings != null) {
            ratings.moved(warp.get().key(), Warp.key(newName));
        }
        return WarpResult.RENAMED;
    }

    public WarpResult delete(CommandSender actor, String name) {
        Optional<Warp> warp = visibleTo(actor, name);
        if (warp.isEmpty()) {
            return WarpResult.NOT_FOUND;
        }
        if (!canManage(actor, warp.get())) {
            return WarpResult.NOT_ALLOWED;
        }
        warps.remove(warp.get().key());
        repository.delete(warp.get().name());
        if (ratings != null) {
            ratings.moved(warp.get().key(), null);
        }
        return WarpResult.DELETED;
    }

    // ---- teleport ----

    public CompletableFuture<TeleportResult> teleport(Player player, Warp warp) {
        if (!canUse(player, warp)) {
            messages.send(player, "error.no-access", Placeholders.of("warp", warp.name()));
            nexus.sounds().play(player, "error");
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        long remaining = nexus.cooldowns().remaining(player.getUniqueId(), COOLDOWN_KEY);
        if (remaining > 0 && !player.hasPermission("nexuswarps.bypass.cooldown")) {
            nexus.coreMessages().send(player, "general.on-cooldown",
                    Placeholders.of("time", nexus.time().formatMillis(remaining)));
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        Location target = warp.location().toLocation();
        if (target == null) {
            messages.send(player, "error.world-missing", Placeholders.of("warp", warp.name(), "world", warp.location().world()));
            return CompletableFuture.completedFuture(TeleportResult.FAILED);
        }
        if (settings.isBlockedFrom(player.getWorld().getName()) && !player.hasPermission("nexuswarps.bypass.disabled-worlds")) {
            messages.send(player, "error.blocked-world", Placeholders.of("world", player.getWorld().getName()));
            nexus.sounds().play(player, "error");
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        double price = priceFor(player, warp);
        if (price > 0) {
            if (!nexus.economy().isAvailable()) {
                nexus.coreMessages().send(player, "general.economy-unavailable");
                return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
            }
            if (!nexus.economy().has(player, price)) {
                messages.send(player, "error.cannot-afford", placeholders(warp).add("price", nexus.economy().format(price)));
                nexus.sounds().play(player, "error");
                return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
            }
        }
        TeleportRequest defaults = nexus.teleports().defaults();
        int delay = player.hasPermission("nexuswarps.bypass.delay") ? 0
                : settings.teleportDelay() >= 0 ? settings.teleportDelay() : defaults.delaySeconds();
        TeleportRequest request = new TeleportRequest(delay, settings.cancelOnMove(), settings.cancelOnDamage(),
                settings.checkSafe(), defaults.bypassPermission(), "warp");
        return nexus.teleports().teleport(player, target, request).thenApply(result -> {
            if (result == TeleportResult.SUCCESS && price > 0) {
                // Charged after arriving, so a cancelled warm-up costs nothing.
                EconomyResult paid = nexus.economy().withdraw(player, price);
                if (paid.success()) {
                    messages.send(player, "warp.paid", placeholders(warp).add("price", nexus.economy().format(price)));
                    if (!warp.isServerWarp()) {
                        nexus.economy().deposit(org.bukkit.Bukkit.getOfflinePlayer(warp.owner()), price);
                    }
                } else {
                    messages.send(player, "error.cannot-afford", placeholders(warp).add("price", nexus.economy().format(price)));
                }
            }
            if (result == TeleportResult.SUCCESS) {
                messages.send(player, "warp.teleported", placeholders(warp));
                if (settings.cooldownSeconds() > 0) {
                    nexus.cooldowns().set(player.getUniqueId(), COOLDOWN_KEY, settings.cooldownSeconds() * 1000L);
                }
                if (settings.countOwnVisits() || !warp.isOwnedBy(player.getUniqueId())) {
                    get(warp.name()).ifPresent(w -> warps.put(w.key(), w.withVisits(w.visits() + 1)));
                    repository.addVisit(warp.name());
                }
            }
            return result;
        });
    }

    // ---- messages ----

    public Placeholders placeholders(Warp warp) {
        String serverOwner = messages.file().getString("server-owner", "Server");
        String none = messages.file().getString("no-description", "No description");
        return Placeholders.create()
                .add("warp", warp.name())
                .add("owner", warp.isServerWarp() ? serverOwner : warp.ownerName())
                .add("description", warp.description().isEmpty() ? none : warp.description())
                .add("visits", warp.visits())
                .add("world", warp.location().world())
                .add("x", (long) Math.floor(warp.location().x()))
                .add("y", (long) Math.floor(warp.location().y()))
                .add("z", (long) Math.floor(warp.location().z()))
                .parsed("type", messages.file().getString(warp.isServerWarp() ? "type.server" : "type.player",
                        warp.isServerWarp() ? "Server warp" : "Player warp"))
                .parsed("visibility", messages.file().getString(warp.isPublic() ? "visibility.public" : "visibility.private",
                        warp.isPublic() ? "Public" : "Private"))
                .add("permission", warp.permission() == null ? "-" : warp.permission())
                .add("category", settings.categoryOf(warp).id())
                .parsed("category_name", settings.categoryOf(warp).name())
                .add("cost", warp.cost() > 0 ? nexus.economy().format(warp.cost())
                        : messages.file().getString("free", "Free"))
                .add("rating", ratings == null ? "-" : ratings.format(warp.key()))
                .add("stars", ratings == null ? "" : ratings.stars(warp.key()))
                .add("ratings", ratings == null ? 0 : ratings.score(warp.key()).count());
    }

    private WarpRatings ratings;

    /** Warp ratings (Stage 5), set by NexusWarps after loading. */
    public void ratings(WarpRatings ratings) {
        this.ratings = ratings;
    }

    public WarpRatings ratings() {
        return ratings;
    }

    public void report(CommandSender sender, WarpResult result, String name, String extra) {
        Placeholders ph = Placeholders.create().add("warp", name == null ? "" : name).add("value", extra == null ? "" : extra)
                .add("max_price", nexus.economy().format(settings.maxVisitCost()))
                .add("max", settings.maxDescriptionLength())
                .add("cost", nexus.economy().format(settings.createCost()));
        if (sender instanceof Player p) {
            ph.add("limit", limitText(p));
        }
        messages.send(sender, result.messageKey(), ph);
        if (sender instanceof Player p) {
            nexus.sounds().play(p, result.success() ? "success" : "error");
        }
    }
}
