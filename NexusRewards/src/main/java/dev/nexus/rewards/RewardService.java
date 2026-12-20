package dev.nexus.rewards;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.player.NexusPlayer;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.ToLongFunction;

/**
 * Daily rewards with streaks, streak milestones and a streak bonus; playtime, rank, weekly and monthly rewards; a
 * claim history; and anti-exploit rules (AFK time doesn't count for playtime rewards, a daily-claim limit per IP
 * address, a minimum playtime before the first claim).
 */
public final class RewardService implements Listener {

    private static final long DAY = 86_400_000L;

    /** Daily reward state shown in the menu. */
    public enum DayState { CLAIMED, TODAY, CLAIMED_TODAY, UPCOMING }

    private final NexusRewards plugin;
    private final NexusAPI nexus;
    private final RewardRepository repository;
    private final Map<UUID, PlayerRewards> cache = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActive = new ConcurrentHashMap<>();
    private final Map<UUID, String> ipHashes = new ConcurrentHashMap<>();
    private final Map<String, Integer> ipClaims = new ConcurrentHashMap<>();
    private LongSupplier clock = System::currentTimeMillis;
    private ToLongFunction<Player> totalPlaytime;
    private ToLongFunction<Player> playtime;

    public RewardService(NexusRewards plugin, NexusAPI nexus, RewardRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
        this.totalPlaytime = p -> nexus.players().get(p).map(NexusPlayer::playtimeSeconds).orElse(0L);
        resetPlaytime();
    }

    /** Playtime for playtime rewards: active (AFK-free) time, or all online time with count-afk-playtime. */
    void resetPlaytime() {
        this.playtime = p -> {
            if (countAfk()) {
                return totalPlaytime.applyAsLong(p);
            }
            PlayerRewards d = cache.get(p.getUniqueId());
            return d == null ? 0 : Math.max(0, d.activeSeconds());
        };
    }

    public RewardRepository repository() {
        return repository;
    }

    /** For tests: replace the clock and the playtime source. */
    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    void setPlaytime(ToLongFunction<Player> playtime) {
        this.playtime = playtime;
    }

    void setTotalPlaytime(ToLongFunction<Player> playtime) {
        this.totalPlaytime = playtime;
    }

    private boolean countAfk() {
        return plugin.settingsFile().getBoolean("anti-exploit.count-afk-playtime", false);
    }

    private RewardConfig config() {
        return plugin.rewardConfig();
    }

    // ---------------------------------------------------------------- data

    public CompletableFuture<PlayerRewards> load(UUID uuid) {
        PlayerRewards cached = cache.get(uuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        CompletableFuture<PlayerRewards> result = new CompletableFuture<>();
        repository.load(uuid).whenComplete((data, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load reward data of " + uuid + ": " + error);
                result.completeExceptionally(error);
                return;
            }
            PlayerRewards existing = cache.putIfAbsent(uuid, data);
            PlayerRewards loaded = existing != null ? existing : data;
            if (loaded.activeSeconds < 0) {
                // First time with AFK-free counting (new player or upgrade): start from the total playtime.
                Player online = plugin.getServer().getPlayer(uuid);
                loaded.activeSeconds = online == null ? 0 : totalPlaytime.applyAsLong(online);
                repository.saveStreak(uuid, loaded).exceptionally(e -> log("save playtime", e));
            }
            result.complete(loaded);
        }));
        return result;
    }

    public PlayerRewards data(UUID uuid) {
        return cache.get(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        lastActive.put(p.getUniqueId(), clock.getAsLong());
        loadIp(p);
        load(p.getUniqueId()).thenAccept(d -> {
            long delay = Math.max(0, plugin.settingsFile().getLong("notify.join-delay-ticks", 60));
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && plugin.settingsFile().getBoolean("notify.on-join", true)) {
                    int ready = Math.max(claimableCount(p), plugin.checklist() == null ? 0 : plugin.checklist().ready(p));
                    if (ready > 0) {
                        plugin.messages().send(p, "notify.join", Placeholders.of("count", ready));
                    }
                }
            }, delay);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        PlayerRewards d = cache.remove(uuid);
        if (d != null && !countAfk()) {
            repository.saveStreak(uuid, d).exceptionally(e -> log("save playtime", e));
        }
        lastActive.remove(uuid);
        ipHashes.remove(uuid);
    }

    // ---------------------------------------------------------------- AFK-free playtime

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        var from = event.getFrom();
        var to = event.getTo();
        if (from.getYaw() != to.getYaw() || from.getPitch() != to.getPitch() || from.distanceSquared(to) > 0.04) {
            lastActive.put(event.getPlayer().getUniqueId(), clock.getAsLong());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(io.papermc.paper.event.player.AsyncChatEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), clock.getAsLong());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), clock.getAsLong());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), clock.getAsLong());
    }

    public void markActive(Player player) {
        lastActive.put(player.getUniqueId(), clock.getAsLong());
    }

    /** Writes everyone's AFK-free playtime (server stop). Blocks on the database: only call on disable. */
    public void saveAll() {
        if (countAfk()) {
            return;
        }
        for (var entry : cache.entrySet()) {
            try {
                repository.saveStreak(entry.getKey(), entry.getValue()).get(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                plugin.getLogger().warning("Could not save playtime for " + entry.getKey() + ": " + e);
            }
        }
    }

    /** True when the player did something within {@code anti-exploit.afk-after-minutes}. */
    public boolean isActive(Player player) {
        long after = Math.max(1, plugin.settingsFile().getLong("anti-exploit.afk-after-minutes", 5)) * 60_000L;
        Long last = lastActive.get(player.getUniqueId());
        return last != null && clock.getAsLong() - last < after;
    }

    /**
     * Adds {@code seconds} of playtime to every online player who isn't AFK (run once a minute). Saved every
     * {@code saveEvery} calls and when the player leaves.
     */
    public void countActive(long seconds, boolean save) {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            PlayerRewards d = cache.get(p.getUniqueId());
            if (d == null || d.activeSeconds < 0) {
                continue;
            }
            if (isActive(p)) {
                d.activeSeconds += seconds;
            }
            if (save) {
                repository.saveStreak(p.getUniqueId(), d).exceptionally(e -> log("save playtime", e));
            }
        }
    }

    // ---------------------------------------------------------------- anti-exploit: IP limit, minimum playtime

    /**
     * HMAC-SHA256 of the address keyed with the server's secret ({@code anti-exploit.ip-hash-secret}). Unlike a plain
     * hash, the stored value can't be reversed by hashing all ~4 billion IPv4 addresses without the secret (Stage 5
     * security fix). Hex, 64 characters.
     */
    static String hashIp(String address, byte[] secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret, "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(address.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The secret for IP hashes. Created (32 random bytes, Base64) and saved in config.yml on first use. Servers of a
     * network that should share IP limits need the same secret.
     */
    byte[] ipSecret() {
        String value = plugin.settingsFile().getString("anti-exploit.ip-hash-secret", "");
        if (value == null || value.isBlank()) {
            byte[] fresh = new byte[32];
            new java.security.SecureRandom().nextBytes(fresh);
            value = java.util.Base64.getEncoder().encodeToString(fresh);
            plugin.settingsFile().set("anti-exploit.ip-hash-secret", value);
            plugin.settingsFile().save();
            plugin.getLogger().info("Created a new secret for IP hashes (anti-exploit.ip-hash-secret in config.yml).");
        }
        try {
            return java.util.Base64.getDecoder().decode(value.trim());
        } catch (IllegalArgumentException e) {
            return value.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** Reads how many daily rewards were claimed from this player's IP address today. */
    public void loadIp(Player player) {
        var address = player.getAddress();
        if (address == null || address.getAddress() == null) {
            return;
        }
        String hash = hashIp(address.getAddress().getHostAddress(), ipSecret());
        ipHashes.put(player.getUniqueId(), hash);
        long day = ipDay();
        repository.ipClaims(hash, day).whenComplete((count, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not read daily claims per IP: " + error);
                return;
            }
            ipClaims.keySet().removeIf(k -> !k.endsWith(":" + day)); // earlier days
            ipClaims.merge(hash + ":" + day, count, Math::max);
        }));
    }

    /** Null when the player may claim; otherwise why not (minimum playtime). */
    private RewardResult tooNew(Player player) {
        long minutes = plugin.settingsFile().getLong("anti-exploit.min-playtime-minutes", 0);
        return minutes > 0 && totalPlaytime.applyAsLong(player) < minutes * 60 ? RewardResult.TOO_NEW : null;
    }

    /** Minutes of playtime a new player still needs before claiming (0 = may claim). */
    public long minutesUntilClaims(Player player) {
        long minutes = plugin.settingsFile().getLong("anti-exploit.min-playtime-minutes", 0);
        return Math.max(0, minutes - totalPlaytime.applyAsLong(player) / 60);
    }

    // ---------------------------------------------------------------- daily

    /** Today's calendar day in the daily time zone (for the per-IP limit). */
    private long ipDay() {
        return LocalDate.ofInstant(Instant.ofEpochMilli(clock.getAsLong()), config().zone()).toEpochDay();
    }

    private long dayNumber(long millis) {
        if (config().calendarMode()) {
            return LocalDate.ofInstant(Instant.ofEpochMilli(millis), config().zone()).toEpochDay();
        }
        return millis / DAY;
    }

    /** True when the daily reward can be claimed now. */
    public boolean dailyReady(PlayerRewards d) {
        if (d.lastDaily <= 0) {
            return true;
        }
        long now = clock.getAsLong();
        return config().calendarMode() ? dayNumber(now) > dayNumber(d.lastDaily) : now - d.lastDaily >= DAY;
    }

    /** True when claiming now continues the streak (last claim was "yesterday"). */
    private boolean streakContinues(PlayerRewards d) {
        if (d.lastDaily <= 0 || d.streak <= 0) {
            return false;
        }
        if (!config().resetOnMiss()) {
            return true;
        }
        long now = clock.getAsLong();
        if (config().calendarMode()) {
            return dayNumber(now) - dayNumber(d.lastDaily) <= 1;
        }
        return now - d.lastDaily < 2 * DAY;
    }

    /** The streak the player has now, counting a missed day as a reset. */
    public int currentStreak(PlayerRewards d) {
        if (!dailyReady(d)) {
            return d.streak;
        }
        return streakContinues(d) ? d.streak : 0;
    }

    /** Day of the cycle (1-based) the given streak value lands on. */
    public int dayFor(int streak) {
        int size = config().days().size();
        if (size == 0 || streak <= 0) {
            return 1;
        }
        return config().cycle() ? ((streak - 1) % size) + 1 : Math.min(streak, size);
    }

    /** The day that is claimable now, or that was claimed today. */
    public int currentDay(PlayerRewards d) {
        return dailyReady(d) ? dayFor(currentStreak(d) + 1) : dayFor(d.streak);
    }

    public DayState dayState(PlayerRewards d, int day) {
        int current = currentDay(d);
        boolean ready = dailyReady(d);
        if (day < current) {
            return DayState.CLAIMED;
        }
        if (day == current) {
            return ready ? DayState.TODAY : DayState.CLAIMED_TODAY;
        }
        return DayState.UPCOMING;
    }

    /** Milliseconds until the next daily reward. */
    public long untilNextDaily(PlayerRewards d) {
        if (dailyReady(d)) {
            return 0;
        }
        long now = clock.getAsLong();
        if (config().calendarMode()) {
            long next = LocalDate.ofInstant(Instant.ofEpochMilli(now), config().zone()).plusDays(1)
                    .atStartOfDay(config().zone()).toInstant().toEpochMilli();
            return Math.max(0, next - now);
        }
        return Math.max(0, d.lastDaily + DAY - now);
    }

    public RewardResult claimDaily(Player player) {
        if (config().days().isEmpty()) {
            return RewardResult.DISABLED;
        }
        if (!nexus.permissions().has(player, "nexusrewards.daily")) {
            return RewardResult.NO_PERMISSION;
        }
        PlayerRewards d = cache.get(player.getUniqueId());
        if (d == null) {
            return RewardResult.NOT_LOADED;
        }
        if (!dailyReady(d)) {
            return RewardResult.ALREADY_CLAIMED;
        }
        RewardResult blocked = tooNew(player);
        if (blocked != null) {
            return blocked;
        }
        int ipLimit = plugin.settingsFile().getInt("anti-exploit.max-daily-claims-per-ip", 0);
        String ipKey = null;
        if (ipLimit > 0 && !nexus.permissions().has(player, "nexusrewards.bypass.ip-limit")) {
            String hash = ipHashes.get(player.getUniqueId());
            if (hash != null) {
                ipKey = hash + ":" + ipDay();
                Integer used = ipClaims.get(ipKey);
                if (used == null) {
                    // A new day started since the count was read: read today's count, then the player can claim.
                    loadIp(player);
                    return RewardResult.NOT_LOADED;
                }
                if (used >= ipLimit) {
                    return RewardResult.IP_LIMIT;
                }
            }
        }
        int newStreak = currentStreak(d) + 1;
        RewardConfig.Entry day = config().days().get(dayFor(newStreak) - 1);
        RewardConfig.Entry milestone = config().milestones().get(newStreak);
        if (!give(player, day, milestone)) {
            return RewardResult.NO_SPACE;
        }
        double bonusPercent = config().streakBonus(newStreak);
        double bonus = Math.round(day.rewards().money() * bonusPercent) / 100.0;
        if (bonus > 0 && nexus.economy().isAvailable() && nexus.economy().deposit(player, bonus).success()) {
            plugin.messages().send(player, "daily.streak-bonus", Placeholders.create()
                    .add("percent", (long) Math.floor(bonusPercent)).add("money", nexus.economy().format(bonus)));
        }
        d.streak = newStreak;
        d.best = Math.max(d.best, newStreak);
        d.total++;
        d.lastDaily = clock.getAsLong();
        repository.saveStreak(player.getUniqueId(), d).exceptionally(e -> log("save streak", e));
        if (ipKey != null) {
            int used = ipClaims.merge(ipKey, 1, Integer::sum);
            String[] parts = ipKey.split(":");
            repository.saveIpClaims(parts[0], Long.parseLong(parts[1]), used).exceptionally(e -> log("save IP claims", e));
        }
        history(player.getUniqueId(), "daily:" + day.id(), day.name());
        if (milestone != null) {
            history(player.getUniqueId(), "milestone:" + newStreak, milestone.name());
            plugin.messages().send(player, "milestone", Placeholders.create().add("streak", newStreak)
                    .parsed("reward", milestone.name()));
        }
        return RewardResult.CLAIMED;
    }

    /** Gives one or two bundles, checking that the items of both fit when the config refuses on a full inventory. */
    private boolean give(Player player, RewardConfig.Entry first, RewardConfig.Entry second) {
        RewardBundle a = first.rewards();
        RewardBundle b = second == null ? RewardBundle.EMPTY : second.rewards();
        boolean refuse = !plugin.settingsFile().getString("rewards.when-inventory-full", "refuse").equalsIgnoreCase("drop");
        if (refuse) {
            java.util.List<org.bukkit.inventory.ItemStack> all = new java.util.ArrayList<>(a.items());
            all.addAll(b.items());
            if (!dev.nexus.core.util.InventoryUtil.fitsAll(player.getInventory(), all)) {
                return false;
            }
        }
        a.give(nexus, player, RewardBundle.Overflow.DROP, null);
        b.give(nexus, player, RewardBundle.Overflow.DROP, null);
        return true;
    }

    // ---------------------------------------------------------------- checklist streak

    private static final String CHECKLIST_KEY = "checklist";

    private long calendarDay(long millis) {
        return LocalDate.ofInstant(Instant.ofEpochMilli(millis), config().zone()).toEpochDay();
    }

    /**
     * The checklist streak the player holds today: days in a row on which they used the claim button for enough entries.
     * Kept in the claim table under the key "checklist" (claim time = last day, times = streak). 0 after a missed day.
     */
    public int checklistStreak(PlayerRewards d) {
        PlayerRewards.Claim c = d.claims.get(CHECKLIST_KEY);
        if (c == null || c.times() <= 0) {
            return 0;
        }
        return calendarDay(clock.getAsLong()) - calendarDay(c.lastClaim()) <= 1 ? c.times() : 0;
    }

    /** Counts today for the checklist streak (once per day) and returns the new streak. */
    public int recordChecklistDay(UUID uuid, PlayerRewards d) {
        PlayerRewards.Claim c = d.claims.get(CHECKLIST_KEY);
        long today = calendarDay(clock.getAsLong());
        int streak;
        if (c != null && calendarDay(c.lastClaim()) == today) {
            return Math.max(1, c.times()); // already counted today
        }
        streak = checklistStreak(d) + 1;
        PlayerRewards.Claim next = new PlayerRewards.Claim(clock.getAsLong(), streak);
        d.claims.put(CHECKLIST_KEY, next);
        repository.saveClaim(uuid, CHECKLIST_KEY, next).exceptionally(e -> log("save checklist streak", e));
        return streak;
    }

    // ---------------------------------------------------------------- playtime and rank

    public long playtimeMinutes(Player player) {
        return playtime.applyAsLong(player) / 60;
    }

    /** How many times this playtime reward can be claimed right now. */
    public int playtimeAvailable(Player player, PlayerRewards d, RewardConfig.Entry e) {
        if (!e.permission().isEmpty() && !nexus.permissions().has(player, e.permission())) {
            return 0;
        }
        long minutes = playtimeMinutes(player);
        PlayerRewards.Claim c = d.claims.get("playtime:" + e.id());
        int taken = c == null ? 0 : c.times();
        long earned = e.repeat() ? minutes / e.amount() : (minutes >= e.amount() ? 1 : 0);
        return (int) Math.max(0, earned - taken);
    }

    /** Minutes of playtime still needed for the next claim of this reward. */
    public long playtimeMissing(Player player, PlayerRewards d, RewardConfig.Entry e) {
        PlayerRewards.Claim c = d.claims.get("playtime:" + e.id());
        int taken = c == null ? 0 : c.times();
        if (!e.repeat() && taken > 0) {
            return -1;
        }
        long target = (long) e.amount() * (e.repeat() ? taken + 1 : 1);
        return Math.max(0, target - playtimeMinutes(player));
    }

    public RewardResult claimPlaytime(Player player, RewardConfig.Entry e) {
        if (e == null) {
            return RewardResult.UNKNOWN;
        }
        PlayerRewards d = cache.get(player.getUniqueId());
        if (d == null) {
            return RewardResult.NOT_LOADED;
        }
        if (!e.permission().isEmpty() && !nexus.permissions().has(player, e.permission())) {
            return RewardResult.NO_PERMISSION;
        }
        if (playtimeAvailable(player, d, e) <= 0) {
            PlayerRewards.Claim c = d.claims.get("playtime:" + e.id());
            return !e.repeat() && c != null ? RewardResult.ALREADY_CLAIMED : RewardResult.NOT_READY;
        }
        RewardResult blocked = tooNew(player);
        if (blocked != null) {
            return blocked;
        }
        if (!give(player, e, null)) {
            return RewardResult.NO_SPACE;
        }
        record(player.getUniqueId(), d, "playtime:" + e.id(), e.name());
        return RewardResult.CLAIMED;
    }

    /** Milliseconds until a rank reward can be claimed again (0 = now). */
    public long rankRemaining(PlayerRewards d, RewardConfig.Entry e) {
        PlayerRewards.Claim c = d.claims.get("rank:" + e.id());
        if (c == null) {
            return 0;
        }
        return Math.max(0, c.lastClaim() + e.amount() * 1000L - clock.getAsLong());
    }

    public boolean hasRankPermission(Player player, RewardConfig.Entry e) {
        return e.permission().isEmpty() || nexus.permissions().has(player, e.permission());
    }

    public RewardResult claimRank(Player player, RewardConfig.Entry e) {
        if (e == null) {
            return RewardResult.UNKNOWN;
        }
        PlayerRewards d = cache.get(player.getUniqueId());
        if (d == null) {
            return RewardResult.NOT_LOADED;
        }
        if (!hasRankPermission(player, e)) {
            return RewardResult.NO_PERMISSION;
        }
        if (rankRemaining(d, e) > 0) {
            return RewardResult.NOT_READY;
        }
        RewardResult blocked = tooNew(player);
        if (blocked != null) {
            return blocked;
        }
        if (!give(player, e, null)) {
            return RewardResult.NO_SPACE;
        }
        record(player.getUniqueId(), d, "rank:" + e.id(), e.name());
        return RewardResult.CLAIMED;
    }

    // ---------------------------------------------------------------- weekly and monthly

    /** Number of the calendar week or month a moment falls in (in the daily time zone). */
    private long periodOf(RewardKind kind, long millis) {
        LocalDate date = LocalDate.ofInstant(Instant.ofEpochMilli(millis), config().zone());
        if (kind == RewardKind.MONTHLY) {
            return date.getYear() * 12L + date.getMonthValue() - 1;
        }
        return date.with(java.time.temporal.TemporalAdjusters.previousOrSame(config().weekStart())).toEpochDay();
    }

    /** True when a weekly or monthly reward wasn't claimed yet this week or month. */
    public boolean periodicReady(PlayerRewards d, RewardKind kind, RewardConfig.Entry e) {
        PlayerRewards.Claim c = d.claims.get(kind.id() + ":" + e.id());
        return c == null || periodOf(kind, c.lastClaim()) != periodOf(kind, clock.getAsLong());
    }

    /** Milliseconds until the next week or month starts. */
    public long untilNextPeriod(RewardKind kind) {
        long now = clock.getAsLong();
        LocalDate today = LocalDate.ofInstant(Instant.ofEpochMilli(now), config().zone());
        LocalDate next = kind == RewardKind.MONTHLY ? today.withDayOfMonth(1).plusMonths(1)
                : today.with(java.time.temporal.TemporalAdjusters.next(config().weekStart()));
        return Math.max(0, next.atStartOfDay(config().zone()).toInstant().toEpochMilli() - now);
    }

    public RewardResult claimPeriodic(Player player, RewardKind kind, RewardConfig.Entry e) {
        if (e == null || (kind != RewardKind.WEEKLY && kind != RewardKind.MONTHLY)) {
            return RewardResult.UNKNOWN;
        }
        PlayerRewards d = cache.get(player.getUniqueId());
        if (d == null) {
            return RewardResult.NOT_LOADED;
        }
        if (!hasRankPermission(player, e)) {
            return RewardResult.NO_PERMISSION;
        }
        if (!periodicReady(d, kind, e)) {
            return RewardResult.ALREADY_CLAIMED;
        }
        RewardResult blocked = tooNew(player);
        if (blocked != null) {
            return blocked;
        }
        if (!give(player, e, null)) {
            return RewardResult.NO_SPACE;
        }
        record(player.getUniqueId(), d, kind.id() + ":" + e.id(), e.name());
        return RewardResult.CLAIMED;
    }

    /** Claims any reward from a list menu. */
    public RewardResult claim(Player player, RewardKind kind, RewardConfig.Entry e) {
        return switch (kind) {
            case PLAYTIME -> claimPlaytime(player, e);
            case RANK -> claimRank(player, e);
            case WEEKLY, MONTHLY -> claimPeriodic(player, kind, e);
        };
    }

    private void record(UUID uuid, PlayerRewards d, String key, String name) {
        PlayerRewards.Claim old = d.claims.get(key);
        PlayerRewards.Claim c = new PlayerRewards.Claim(clock.getAsLong(), old == null ? 1 : old.times() + 1);
        d.claims.put(key, c);
        repository.saveClaim(uuid, key, c).exceptionally(e -> log("save claim", e));
        history(uuid, key, name);
    }

    private void history(UUID uuid, String key, String name) {
        repository.addHistory(uuid, key, name, clock.getAsLong()).exceptionally(e -> log("save reward history", e));
    }

    /** A player's latest claims (main thread). */
    public CompletableFuture<java.util.List<RewardRepository.HistoryEntry>> history(UUID uuid) {
        CompletableFuture<java.util.List<RewardRepository.HistoryEntry>> out = new CompletableFuture<>();
        int size = Math.max(1, plugin.settingsFile().getInt("history.size", 90));
        repository.history(uuid, size).whenComplete((list, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                out.completeExceptionally(error);
            } else {
                out.complete(list);
            }
        }));
        return out;
    }

    /** Rewards ready to claim now: daily (0/1) + playtime claims + rank rewards. */
    public int claimableCount(Player player) {
        PlayerRewards d = cache.get(player.getUniqueId());
        if (d == null) {
            return 0;
        }
        int n = !config().days().isEmpty() && dailyReady(d) && nexus.permissions().has(player, "nexusrewards.daily") ? 1 : 0;
        for (RewardConfig.Entry e : config().playtime()) {
            n += playtimeAvailable(player, d, e);
        }
        for (RewardConfig.Entry e : config().rank()) {
            if (hasRankPermission(player, e) && rankRemaining(d, e) == 0) {
                n++;
            }
        }
        for (RewardKind kind : java.util.List.of(RewardKind.WEEKLY, RewardKind.MONTHLY)) {
            for (RewardConfig.Entry e : config().entries(kind)) {
                if (hasRankPermission(player, e) && periodicReady(d, kind, e)) {
                    n++;
                }
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- admin

    public CompletableFuture<Void> reset(UUID uuid) {
        PlayerRewards d = cache.get(uuid);
        if (d != null) {
            d.streak = 0;
            d.best = 0;
            d.total = 0;
            d.lastDaily = 0;
            d.claims.clear();
        }
        return repository.reset(uuid);
    }

    /** Sets the streak; the next claim continues from it (the last claim is moved to "yesterday"). */
    public void setStreak(UUID uuid, int streak) {
        PlayerRewards d = cache.get(uuid);
        if (d == null) {
            return;
        }
        d.streak = Math.max(0, streak);
        d.best = Math.max(d.best, d.streak);
        long now = clock.getAsLong();
        d.lastDaily = streak <= 0 ? 0 : config().calendarMode()
                ? LocalDate.ofInstant(Instant.ofEpochMilli(now), config().zone()).minus(1, ChronoUnit.DAYS)
                        .atStartOfDay(config().zone()).toInstant().toEpochMilli() + DAY / 2
                : now - DAY;
        repository.saveStreak(uuid, d).exceptionally(e -> log("save streak", e));
    }

    private Void log(String what, Throwable e) {
        plugin.getLogger().warning("Could not " + what + ": " + e);
        return null;
    }
}
