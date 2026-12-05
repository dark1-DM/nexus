package dev.nexus.kits;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.event.NexusPlayerLoadedEvent;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Kit claiming, cooldowns and first-join kits. Claim data of online players is cached. */
public final class KitService implements Listener {

    public static final String BYPASS_COOLDOWN = "nexuskits.bypass.cooldown";
    public static final String BYPASS_COST = "nexuskits.bypass.cost";
    public static final String BYPASS_SCHEDULE = "nexuskits.bypass.schedule";

    /** What a player sees for a kit in the menu. */
    public enum Status { AVAILABLE, COOLDOWN, CLAIMED, LOCKED, LOADING, NOT_STARTED, ENDED }

    private final NexusKits plugin;
    private final NexusAPI nexus;
    private final KitRepository repository;
    private final Map<UUID, Map<String, KitRepository.Usage>> cache = new ConcurrentHashMap<>();
    /** Claim writes that were queued but not yet confirmed by the database (kept in order per player by the lanes). */
    private final java.util.Set<CompletableFuture<Void>> pending = ConcurrentHashMap.newKeySet();

    public KitService(NexusKits plugin, NexusAPI nexus, KitRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
    }

    // ---------------------------------------------------------------- data

    public CompletableFuture<Map<String, KitRepository.Usage>> load(UUID uuid) {
        Map<String, KitRepository.Usage> cached = cache.get(uuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        CompletableFuture<Map<String, KitRepository.Usage>> result = new CompletableFuture<>();
        repository.load(uuid).whenComplete((map, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load kit data of " + uuid + ": " + error);
                result.completeExceptionally(error);
                return;
            }
            Map<String, KitRepository.Usage> existing = cache.putIfAbsent(uuid, new HashMap<>(map));
            result.complete(existing != null ? existing : cache.get(uuid));
        }));
        return result;
    }

    public boolean isLoaded(UUID uuid) {
        return cache.containsKey(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cache.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onFirstJoin(NexusPlayerLoadedEvent event) {
        if (!event.isFirstJoin()) {
            return;
        }
        Player player = event.getPlayer();
        load(player.getUniqueId()).thenAccept(data -> {
            if (!player.isOnline()) {
                return;
            }
            long now = System.currentTimeMillis();
            for (Kit kit : plugin.catalog().all()) {
                if (kit.firstJoin() && !data.containsKey(kit.id()) && !kit.notStartedAt(now) && !kit.endedAt(now)) {
                    kit.rewards().give(nexus, player, RewardBundle.Overflow.DROP, Placeholders.of("kit", kit.id()));
                    record(player.getUniqueId(), kit);
                    plugin.messages().send(player, "kit.first-join", placeholders(kit));
                }
            }
        });
    }

    // ---------------------------------------------------------------- status

    public boolean hasPermission(Player player, Kit kit) {
        return kit.permission().isEmpty() || nexus.permissions().has(player, kit.permission());
    }

    /** Milliseconds until the player can claim again (0 = now). */
    public long remaining(Player player, Kit kit) {
        if (kit.cooldownSeconds() <= 0 || nexus.permissions().has(player, BYPASS_COOLDOWN)) {
            return 0;
        }
        Map<String, KitRepository.Usage> data = cache.get(player.getUniqueId());
        KitRepository.Usage usage = data == null ? null : data.get(kit.id());
        if (usage == null) {
            return 0;
        }
        return Math.max(0, usage.lastClaim() + kit.cooldownSeconds() * 1000 - System.currentTimeMillis());
    }

    public Status status(Player player, Kit kit) {
        if (!hasPermission(player, kit)) {
            return Status.LOCKED;
        }
        Map<String, KitRepository.Usage> data = cache.get(player.getUniqueId());
        if (data == null) {
            return Status.LOADING;
        }
        if (kit.oneTime() && data.containsKey(kit.id()) && !nexus.permissions().has(player, BYPASS_COOLDOWN)) {
            return Status.CLAIMED;
        }
        if (kit.isTimed() && !nexus.permissions().has(player, BYPASS_SCHEDULE)) {
            long now = System.currentTimeMillis();
            if (kit.notStartedAt(now)) {
                return Status.NOT_STARTED;
            }
            if (kit.endedAt(now)) {
                return Status.ENDED;
            }
        }
        return remaining(player, kit) > 0 ? Status.COOLDOWN : Status.AVAILABLE;
    }

    // ---------------------------------------------------------------- claiming

    /** Claims a kit for the player, checking permission, cooldown, space and price. */
    public KitResult claim(Player player, Kit kit) {
        if (kit == null) {
            return KitResult.UNKNOWN_KIT;
        }
        switch (status(player, kit)) {
            case LOCKED -> {
                return KitResult.NO_PERMISSION;
            }
            case LOADING -> {
                return KitResult.NOT_LOADED;
            }
            case CLAIMED -> {
                return KitResult.ALREADY_CLAIMED;
            }
            case COOLDOWN -> {
                return KitResult.COOLDOWN;
            }
            case NOT_STARTED -> {
                return KitResult.NOT_STARTED;
            }
            case ENDED -> {
                return KitResult.ENDED;
            }
            default -> {
            }
        }
        boolean refuseWhenFull = !plugin.settingsFile().getString("kits.when-inventory-full", "refuse").equalsIgnoreCase("drop");
        if (refuseWhenFull && !kit.rewards().fits(player)) {
            return KitResult.NO_SPACE;
        }
        boolean pay = kit.cost() > 0 && !nexus.permissions().has(player, BYPASS_COST);
        if (pay) {
            if (!nexus.economy().isAvailable()) {
                return KitResult.ECONOMY_UNAVAILABLE;
            }
            if (!nexus.economy().withdraw(player, kit.cost()).success()) {
                return KitResult.NOT_ENOUGH_MONEY;
            }
        }
        kit.rewards().give(nexus, player, RewardBundle.Overflow.DROP, Placeholders.of("kit", kit.id()));
        record(player.getUniqueId(), kit);
        return KitResult.CLAIMED;
    }

    /** Admin give: no permission, cooldown or price checks; the claim is not recorded. Items that don't fit drop. */
    public void give(Player target, Kit kit) {
        kit.rewards().give(nexus, target, RewardBundle.Overflow.DROP, Placeholders.of("kit", kit.id()));
    }

    private void record(UUID uuid, Kit kit) {
        Map<String, KitRepository.Usage> data = cache.computeIfAbsent(uuid, u -> new HashMap<>());
        KitRepository.Usage old = data.get(kit.id());
        KitRepository.Usage usage = new KitRepository.Usage(System.currentTimeMillis(), old == null ? 1 : old.uses() + 1);
        data.put(kit.id(), usage);
        track(repository.save(uuid, kit.id(), usage));
    }

    /** Remembers a queued write so a shutdown can wait for it; failures are logged. */
    private CompletableFuture<Void> track(CompletableFuture<Void> write) {
        CompletableFuture<Void> tracked = write.exceptionally(e -> {
            plugin.getLogger().warning("Could not save kit data: " + e);
            return null;
        });
        pending.add(tracked);
        tracked.whenComplete((v, e) -> pending.remove(tracked));
        return tracked;
    }

    /** Waits until every queued claim and reset write has reached the database (used on shutdown and in tests). */
    public boolean awaitPending(long timeoutMillis) {
        long end = System.currentTimeMillis() + timeoutMillis;
        for (CompletableFuture<Void> f : new java.util.ArrayList<>(pending)) {
            try {
                f.get(Math.max(1, end - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                return false;
            }
        }
        return pending.isEmpty();
    }

    /** Clears cooldowns (one kit, or all when {@code kit} is null) for a player, online or not. */
    public CompletableFuture<Void> reset(UUID uuid, String kit) {
        Map<String, KitRepository.Usage> data = cache.get(uuid);
        if (data != null) {
            if (kit == null) {
                data.clear();
            } else {
                data.remove(kit);
            }
        }
        return track(repository.reset(uuid, kit));
    }

    public Placeholders placeholders(Kit kit) {
        String none = plugin.messages().file().getString("format.no-date", "-");
        long now = System.currentTimeMillis();
        return Placeholders.create()
                .add("available_from", kit.availableFrom() > 0 ? plugin.catalog().formatTime(kit.availableFrom()) : none)
                .add("available_until", kit.availableUntil() > 0 ? plugin.catalog().formatTime(kit.availableUntil()) : none)
                .add("starts_in", nexus.time().formatMillis(Math.max(0, kit.availableFrom() - now)))
                .add("ends_in", kit.availableUntil() > 0
                        ? nexus.time().formatMillis(Math.max(0, kit.availableUntil() - now)) : none)
                .add("permission", kit.permission().isEmpty() ? none : kit.permission())
                .add("one_time", yesNo(kit.oneTime()))
                .add("first_join", yesNo(kit.firstJoin()))
                .add("item_count", String.valueOf(kit.rewards().items().size()))
                .add("kit", kit.id())
                .parsed("kit_name", kit.displayName())
                .add("cost", nexus.economy().format(kit.cost()))
                .add("cooldown", kit.cooldownSeconds() <= 0
                        ? plugin.messages().file().getString("format.no-cooldown", "none")
                        : nexus.time().formatSeconds(kit.cooldownSeconds()));
    }

    private String yesNo(boolean value) {
        return plugin.messages().file().getString(value ? "format.true-word" : "format.false-word", value ? "yes" : "no");
    }
}
