package dev.nexus.jobs;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.util.Formula;
import dev.nexus.jobs.event.JobChangeEvent;
import dev.nexus.jobs.event.JobLevelUpEvent;
import dev.nexus.jobs.event.JobPaymentEvent;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Jobs: membership, payments, job XP and levels, daily limits, salaries, perks and leaderboards.
 * <p>
 * Payments come only from NexusCore's {@link NexusProgressEvent} (one event per action, after protection plugins)
 * plus NexusJobs' own EXPLORE action, so an action never pays twice. Money is collected per player and paid
 * through the configured economy in batches ({@code payments.batch-ticks}), and on quit and shutdown.
 * <p>
 * When Jobs Reborn is installed and {@code jobsreborn.mode} is {@code auto} (default), NexusJobs pays nothing, gives
 * no salaries or perks and refuses joins, so players are never paid twice for one action.
 * <p>
 * Call on the main thread.
 */
public final class JobService implements Listener {

    public static final String EARNED = "earned";
    public static final String SALARY = "SALARY";

    private final NexusJobs plugin;
    private final NexusAPI nexus;
    private final JobRepository repository;
    private final Map<UUID, PlayerJobs> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Double> unpaid = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAction = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActionbar = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> limitNotified = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Set<Long>> exploredChunks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> placePaid = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, List<JobRepository.TopEntry>> boards = new ConcurrentHashMap<>();
    private final Map<String, Integer> members = new ConcurrentHashMap<>();
    private boolean handedOver;
    private boolean economyWarned;
    private Formula moneyLimit;
    private Formula xpLimit;

    public JobService(NexusJobs plugin, NexusAPI nexus, JobRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
    }

    private JobCatalog catalog() {
        return plugin.catalog();
    }

    private org.bukkit.configuration.file.YamlConfiguration cfg() {
        return plugin.settingsFile().raw();
    }

    public JobRepository repository() {
        return repository;
    }

    // ------------------------------------------------------------------ Jobs Reborn

    /** Checks for Jobs Reborn again (start-up and reload). */
    public void detectJobsReborn() {
        String mode = cfg().getString("jobsreborn.mode", "auto");
        var other = plugin.getServer().getPluginManager().getPlugin("Jobs");
        handedOver = other != null && other.isEnabled() && !"force".equalsIgnoreCase(mode);
        if (handedOver) {
            plugin.getLogger().warning("Jobs Reborn is installed: NexusJobs pays nothing, gives no salaries or perks and refuses"
                    + " joins so no action pays twice. Import levels with /njobs import jobsreborn, then remove Jobs Reborn"
                    + " (or set jobsreborn.mode: force in config.yml to run both).");
        } else if (other != null && other.isEnabled()) {
            plugin.getLogger().warning("Jobs Reborn is installed and jobsreborn.mode is force: both plugins pay for the same actions.");
        }
    }

    /** True while Jobs Reborn owns jobs (NexusJobs is paused). */
    public boolean handedOver() {
        return handedOver;
    }

    // ------------------------------------------------------------------ loading and saving

    public long today() {
        String zone = cfg().getString("limits.time-zone", "");
        ZoneId id;
        try {
            id = zone == null || zone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(zone);
        } catch (Exception e) {
            id = ZoneId.systemDefault();
        }
        return LocalDate.now(id).toEpochDay();
    }

    public CompletableFuture<PlayerJobs> load(Player player) {
        UUID uuid = player.getUniqueId();
        CompletableFuture<PlayerJobs> out = new CompletableFuture<>();
        repository.load(uuid, today()).whenComplete((data, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load jobs of " + player.getName() + ": " + error);
                out.completeExceptionally(error);
                return;
            }
            if (player.isOnline()) {
                cache.put(uuid, data);
                applyPerks(player);
            }
            out.complete(data);
        }));
        return out;
    }

    public PlayerJobs data(UUID uuid) {
        return cache.get(uuid);
    }

    public boolean isLoaded(UUID uuid) {
        return cache.containsKey(uuid);
    }

    /** UUIDs with loaded data (for the staggered autosave). */
    public java.util.List<UUID> loadedPlayers() {
        return java.util.List.copyOf(cache.keySet());
    }

    public CompletableFuture<Void> saveAll() {
        flushPayments();
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (UUID uuid : new ArrayList<>(cache.keySet())) {
            all.add(save(uuid));
        }
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new));
    }

    public CompletableFuture<Void> save(UUID uuid) {
        PlayerJobs d = cache.get(uuid);
        if (d == null) {
            return CompletableFuture.completedFuture(null);
        }
        List<JobRepository.Row> rows = new ArrayList<>();
        d.jobs.forEach((job, e) -> {
            if (e.dirty) {
                rows.add(new JobRepository.Row(job, e.level, e.xp, e.total, e.earned, e.actions, e.active, e.joinedAt));
                e.dirty = false;
            }
        });
        boolean daily = d.dailyDirty;
        d.dailyDirty = false;
        boolean salaryDirty = d.salaryDirty;
        d.salaryDirty = false;
        if (salaryDirty) {
            try {
                repository.saveSalary(uuid, d.salaryStored, d.salaryIntervals).exceptionally(err -> {
                    plugin.getLogger().warning("Could not save the stored salary of " + uuid + ": " + err);
                    return null;
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                plugin.getLogger().warning("Could not save the stored salary of " + uuid + ": the database is shutting down.");
            }
        }
        if (rows.isEmpty() && !daily) {
            return CompletableFuture.completedFuture(null);
        }
        if (nexus.database().isClosed()) {
            plugin.getLogger().warning("Could not save jobs of " + uuid + ": the database was already closed.");
            return CompletableFuture.completedFuture(null);
        }
        try {
            return repository.save(uuid, rows, d.day, d.moneyToday, d.xpToday, daily).exceptionally(err -> {
                plugin.getLogger().warning("Could not save jobs of " + uuid + ": " + err);
                return null;
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            plugin.getLogger().warning("Could not save jobs of " + uuid + ": the database is shutting down.");
            return CompletableFuture.completedFuture(null);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        flush(uuid);
        save(uuid);
        cache.remove(uuid);
        lastAction.remove(uuid);
        lastActionbar.remove(uuid);
        limitNotified.remove(uuid);
        exploredChunks.remove(uuid);
    }

    // ------------------------------------------------------------------ joining and leaving

    /** Why a join or leave did not happen; OK when it did. */
    public enum ChangeResult { OK, UNKNOWN_JOB, NOT_LOADED, PAUSED, NO_PERMISSION, ALREADY, NOT_IN, LIMIT, COOLDOWN, CANCELLED }

    /** Highest number of jobs at once: {@code nexusjobs.max.<n>}, meta {@code nexusjobs-max} or config. */
    public int maxJobs(Player player) {
        int limit = nexus.permissions().getLimit(player, "nexusjobs.max.", "nexusjobs-max", Math.max(1, cfg().getInt("jobs.max-jobs", 2)));
        return limit == PermissionService.UNLIMITED ? Integer.MAX_VALUE : limit;
    }

    public boolean canUse(Player player, Job job) {
        return job.permission().isEmpty() || nexus.permissions().has(player, job.permission());
    }

    private static String joinKey() {
        return "nexusjobs:join";
    }

    private static String leaveKey(String job) {
        return "nexusjobs:leave:" + job;
    }

    /** Milliseconds until the player may join another job, or leave this job (0 = now). */
    public long cooldown(Player player, Job job, boolean join) {
        if (nexus.permissions().has(player, "nexusjobs.bypass.cooldown")) {
            return 0;
        }
        return nexus.cooldowns().remaining(player.getUniqueId(), join ? joinKey() : leaveKey(job.id()));
    }

    public ChangeResult join(Player player, Job job, boolean forced) {
        if (job == null) {
            return ChangeResult.UNKNOWN_JOB;
        }
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null) {
            return ChangeResult.NOT_LOADED;
        }
        if (handedOver && !forced) {
            return ChangeResult.PAUSED;
        }
        if (d.isIn(job.id())) {
            return ChangeResult.ALREADY;
        }
        if (!forced) {
            if (!canUse(player, job)) {
                return ChangeResult.NO_PERMISSION;
            }
            if (d.activeCount() >= maxJobs(player)) {
                return ChangeResult.LIMIT;
            }
            if (cooldown(player, job, true) > 0) {
                return ChangeResult.COOLDOWN;
            }
        }
        JobChangeEvent event = new JobChangeEvent(player, job.id(), JobChangeEvent.Change.JOIN, forced);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return ChangeResult.CANCELLED;
        }
        PlayerJobs.Entry e = d.getOrCreate(job.id());
        e.active = true;
        e.joinedAt = System.currentTimeMillis();
        e.dirty = true;
        long leaveCd = Math.max(0, cfg().getLong("switching.leave-cooldown-seconds", 0)) * 1000;
        if (!forced && leaveCd > 0) {
            nexus.cooldowns().setPersistent(player.getUniqueId(), leaveKey(job.id()), leaveCd);
        }
        applyPerks(player);
        save(player.getUniqueId());
        return ChangeResult.OK;
    }

    public ChangeResult leave(Player player, Job job, boolean forced) {
        if (job == null) {
            return ChangeResult.UNKNOWN_JOB;
        }
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null) {
            return ChangeResult.NOT_LOADED;
        }
        if (!d.isIn(job.id())) {
            return ChangeResult.NOT_IN;
        }
        if (!forced && cooldown(player, job, false) > 0) {
            return ChangeResult.COOLDOWN;
        }
        JobChangeEvent event = new JobChangeEvent(player, job.id(), JobChangeEvent.Change.LEAVE, forced);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return ChangeResult.CANCELLED;
        }
        PlayerJobs.Entry e = d.get(job.id());
        e.active = false;
        if (cfg().getBoolean("switching.reset-progress-on-leave", false)) {
            e.level = 1;
            e.xp = 0;
        }
        e.dirty = true;
        removePerks(player, job);
        long joinCd = Math.max(0, cfg().getLong("switching.join-cooldown-seconds", 0)) * 1000;
        if (!forced && joinCd > 0) {
            nexus.cooldowns().setPersistent(player.getUniqueId(), joinKey(), joinCd);
        }
        save(player.getUniqueId());
        return ChangeResult.OK;
    }

    public List<Job> activeJobs(UUID uuid) {
        PlayerJobs d = cache.get(uuid);
        List<Job> out = new ArrayList<>();
        if (d == null) {
            return out;
        }
        for (Job j : catalog().all()) {
            PlayerJobs.Entry e = d.jobs.get(j.id());
            if (e != null && e.active) {
                out.add(j);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ payments

    private boolean countsFor(Player player) {
        GameMode gm = player.getGameMode();
        if ((gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) && !cfg().getBoolean("payments.pay-creative", false)) {
            return false;
        }
        return !cfg().getStringList("payments.disabled-worlds").contains(player.getWorld().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onProgress(NexusProgressEvent event) {
        double factor = 1;
        if (event.type() == ProgressType.MOB_KILL && event.source() instanceof EntityDeathEvent death
                && death.getEntity().getEntitySpawnReason() == CreatureSpawnEvent.SpawnReason.SPAWNER) {
            factor = Math.max(0, cfg().getDouble("payments.spawner-mob-multiplier", 0.2));
        }
        PlayerJobs d = cache.get(event.player().getUniqueId());
        if (d == null || d.activeCount() == 0) {
            return;
        }
        if (event.type() == ProgressType.BLOCK_PLACE && event.location() != null && !placeAllowed(event.location())) {
            return;
        }
        handle(event.player(), event.type().name(), event.key(), event.amount(), event.playerPlaced(), factor);
    }

    /** A spot pays for BLOCK_PLACE once per {@code payments.block-place-cooldown-seconds}. */
    private boolean placeAllowed(org.bukkit.Location loc) {
        long window = Math.max(0, cfg().getLong("payments.block-place-cooldown-seconds", 3600)) * 1000;
        if (window == 0 || loc.getWorld() == null) {
            return true;
        }
        long now = System.currentTimeMillis();
        String key = loc.getWorld().getName() + ':' + loc.getBlockX() + ':' + loc.getBlockY() + ':' + loc.getBlockZ();
        Long last = placePaid.get(key);
        if (last != null && now - last < window) {
            return false;
        }
        if (placePaid.size() > 200_000) {
            placePaid.values().removeIf(t -> now - t >= window);
        }
        placePaid.put(key, now);
        return true;
    }

    /** Pays every active job of the player for one action. Returns the money paid (before batching). */
    public double handle(Player player, String type, String key, int amount, boolean placed, double factor) {
        if (handedOver || factor <= 0 || !countsFor(player)) {
            return 0;
        }
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null || d.activeCount() == 0) {
            return 0;
        }
        rollDay(d);
        double paid = 0;
        for (Job job : activeJobs(player.getUniqueId())) {
            double money = 0;
            double xp = 0;
            for (ProgressSource src : job.actions()) {
                int n = src.matches(type, key, amount, placed);
                if (n > 0) {
                    money += src.value("money") * n;
                    xp += src.value("xp") * n;
                }
            }
            if (money <= 0 && xp <= 0) {
                continue;
            }
            paid += pay(player, d, job, type, money * factor, xp * factor, true);
        }
        return paid;
    }

    /** Applies multipliers, the payment event and daily limits, then pays. Returns the money paid. */
    double pay(Player player, PlayerJobs d, Job job, String action, double money, double xp, boolean show) {
        PlayerJobs.Entry e = d.get(job.id());
        double boost = boost(player);
        boolean salary = SALARY.equals(action);
        if (!salary) {
            money *= Math.max(0, cfg().getDouble("payments.money-multiplier", 1)) * job.incomeMultiplier(e.level) * boost;
            xp *= Math.max(0, cfg().getDouble("payments.xp-multiplier", 1)) * job.xpMultiplier(e.level) * boost;
        }
        if (!nexus.economy().isAvailable()) {
            if (money > 0 && !economyWarned) {
                economyWarned = true;
                plugin.getLogger().warning("No economy is available (install Vault and an economy plugin, or NexusEconomy):"
                        + " jobs give XP but no money.");
            }
            money = 0;
        }
        JobPaymentEvent event = new JobPaymentEvent(player, job.id(), action, money, xp);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return 0;
        }
        money = event.getMoney();
        xp = event.getXp();
        if (!salary || cfg().getBoolean("salary.counts-toward-limit", false)) {
            double moneyLimit = limit("money", d);
            if (moneyLimit >= 0 && money > 0) {
                double left = Math.max(0, moneyLimit - d.moneyToday);
                if (left < money) {
                    money = left;
                    notifyLimit(player, "money", moneyLimit);
                }
            }
            double xpLimit = limit("xp", d);
            if (xpLimit >= 0 && xp > 0) {
                double left = Math.max(0, xpLimit - d.xpToday);
                if (left < xp) {
                    xp = left;
                    notifyLimit(player, "xp", xpLimit);
                }
            }
            if (money > 0 || xp > 0) {
                d.moneyToday += money;
                d.xpToday += xp;
                d.dailyDirty = true;
            }
        }
        if (money <= 0 && xp <= 0) {
            return 0;
        }
        lastAction.put(player.getUniqueId(), System.currentTimeMillis());
        if (money > 0) {
            if (salary && salaryOnClaim()) {
                d.salaryStored += money;
                d.salaryDirty = true;
            } else {
                unpaid.merge(player.getUniqueId(), money, Double::sum);
            }
            e.earned += money;
        }
        if (!salary) {
            e.actions++;
        }
        e.dirty = true;
        addXp(player, job, e, xp);
        if (show) {
            showPayment(player, job, e, money, xp);
        }
        return money;
    }

    /** XP and money boost from {@code nexusjobs.boost.<percent>} or meta {@code nexusjobs-boost}. */
    public double boost(Player player) {
        int b = nexus.permissions().getLimit(player, "nexusjobs.boost.", "nexusjobs-boost", 0);
        if (b == PermissionService.UNLIMITED) {
            b = 0;
        }
        return 1 + Math.max(0, b) / 100.0;
    }

    /** Reads the daily limit formulas (start-up and reload). */
    public void configure() {
        moneyLimit = limitFormula("money");
        xpLimit = limitFormula("xp");
    }

    private Formula limitFormula(String kind) {
        String text = cfg().getString("limits." + kind, "");
        // An unquoted "off" or "no" is the boolean false in YAML and comes back as "false".
        if (text == null || text.isBlank() || text.equals("-1") || text.equalsIgnoreCase("none") || text.equalsIgnoreCase("off") || text.equalsIgnoreCase("false") || text.equalsIgnoreCase("no")) {
            return null;
        }
        try {
            return Formula.parse(text, java.util.Set.of("level"));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("config.yml limits." + kind + ": " + e.getMessage() + "; no " + kind + " limit.");
            return null;
        }
    }

    /** Daily limit for "money" or "xp" (variable {@code level} = sum of active job levels), or -1 = none. */
    public double limit(String kind, PlayerJobs d) {
        Formula f = kind.equals("money") ? moneyLimit : xpLimit;
        if (f == null) {
            return -1;
        }
        double v = f.eval("level", d.activeLevels());
        return v < 0 ? -1 : v;
    }

    private void notifyLimit(Player player, String kind, double limit) {
        if (limitNotified.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>()).add(kind + ":" + today())) {
            plugin.messages().send(player, "limit.reached-" + kind, Placeholders.create()
                    .add("limit", kind.equals("money") ? nexus.economy().format(limit) : format(limit)));
        }
    }

    private void rollDay(PlayerJobs d) {
        long day = today();
        if (d.day != day) {
            d.day = day;
            d.moneyToday = 0;
            d.xpToday = 0;
            d.dailyDirty = true;
        }
    }

    /** Pays out collected money of every online player. */
    public void flushPayments() {
        for (UUID uuid : new ArrayList<>(unpaid.keySet())) {
            flush(uuid);
        }
    }

    private void flush(UUID uuid) {
        Double amount = unpaid.remove(uuid);
        if (amount == null || amount <= 0) {
            return;
        }
        double rounded = Math.floor(amount * 100) / 100.0;
        double rest = amount - rounded;
        if (rest > 1e-9) {
            unpaid.put(uuid, rest); // fractions of a cent are kept for the next batch
        }
        if (rounded <= 0) {
            return;
        }
        EconomyResult r = nexus.economy().deposit(plugin.getServer().getOfflinePlayer(uuid), rounded);
        if (!r.success()) {
            plugin.getLogger().warning("Could not pay " + nexus.economy().format(rounded) + " job money to " + uuid + ": " + r.error());
        }
    }

    /** Money collected but not paid yet (for tests and /jobs stats). */
    public double unpaid(UUID uuid) {
        return unpaid.getOrDefault(uuid, 0.0);
    }

    private void addXp(Player player, Job job, PlayerJobs.Entry e, double xp) {
        if (xp <= 0) {
            return;
        }
        e.total += xp;
        if (e.level >= job.maxLevel()) {
            e.xp = 0;
            return;
        }
        e.xp += xp;
        while (e.level < job.maxLevel() && e.xp >= job.xpFor(e.level)) {
            e.xp -= job.xpFor(e.level);
            e.level++;
            levelUp(player, job, e.level);
        }
        if (e.level >= job.maxLevel()) {
            e.xp = 0;
        }
    }

    private void levelUp(Player player, Job job, int level) {
        Placeholders ph = placeholders(job, level).add("player", player.getName());
        plugin.messages().send(player, "level-up.message", ph);
        int every = cfg().getInt("level-up.broadcast-every", 10);
        if (every > 0 && level % every == 0) {
            plugin.messages().broadcast("level-up.broadcast", ph);
        }
        for (LevelRewards.Entry r : job.rewards().at(level)) {
            r.bundle().give(nexus, player, RewardBundle.Overflow.DROP, ph);
        }
        applyPerks(player);
        plugin.getServer().getPluginManager().callEvent(new JobLevelUpEvent(player, job.id(), level));
    }

    private void showPayment(Player player, Job job, PlayerJobs.Entry e, double money, double xp) {
        String mode = cfg().getString("display.payments", "actionbar");
        if (!"actionbar".equalsIgnoreCase(mode) && !"chat".equalsIgnoreCase(mode)) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastActionbar.get(player.getUniqueId());
        long gap = Math.max(0, cfg().getLong("display.actionbar-interval-ms", 250));
        if ("actionbar".equalsIgnoreCase(mode) && last != null && now - last < gap) {
            return;
        }
        lastActionbar.put(player.getUniqueId(), now);
        Placeholders ph = placeholders(job, e.level).add("money", nexus.economy().format(money)).add("xp", format(xp))
                .add("percent", percent(job, e));
        if ("chat".equalsIgnoreCase(mode)) {
            plugin.messages().send(player, "payment.chat", ph);
        } else {
            player.sendActionBar(plugin.messages().get("payment.actionbar", ph, player));
        }
    }

    // ------------------------------------------------------------------ explore

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (handedOver || event.getTo() == null) {
            return;
        }
        int fx = event.getFrom().getBlockX() >> 4;
        int fz = event.getFrom().getBlockZ() >> 4;
        int tx = event.getTo().getBlockX() >> 4;
        int tz = event.getTo().getBlockZ() >> 4;
        if (fx == tx && fz == tz && event.getFrom().getWorld() == event.getTo().getWorld()) {
            return;
        }
        Player player = event.getPlayer();
        if (!exploresIn(player)) {
            return;
        }
        long packed = ((long) tx << 32) ^ (tz & 0xffffffffL) ^ ((long) event.getTo().getWorld().getName().hashCode() << 48);
        Set<Long> seen = exploredChunks.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
        if (!seen.add(packed)) {
            return;
        }
        if (seen.size() > 4096) {
            seen.clear();
        }
        String world = event.getTo().getWorld().getName();
        int max = Math.max(1, cfg().getInt("explore.paid-players-per-chunk", 5));
        repository.explore(world, tx, tz, player.getUniqueId(), max).whenComplete((pos, err) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (err != null) {
                        plugin.getLogger().warning("Could not record explored chunk: " + err);
                        return;
                    }
                    if (pos != null && pos > 0 && player.isOnline()) {
                        handle(player, JobCatalog.EXPLORE, world, 1, false, 1);
                    }
                }));
    }

    private boolean exploresIn(Player player) {
        for (Job job : activeJobs(player.getUniqueId())) {
            for (ProgressSource s : job.actions()) {
                if (s.type().equals(JobCatalog.EXPLORE)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ salary and perks

    /** Pays the salary of every active job to online players who worked during the last interval. */
    public void paySalaries() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            paySalary(p);
        }
    }

    /** UUIDs of the online players (the keys of the staggered salary and perk tasks). */
    public List<UUID> onlineIds() {
        List<UUID> ids = new ArrayList<>();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            ids.add(p.getUniqueId());
        }
        return ids;
    }

    /** Staggered task action: pays one player's salary, if they are still online. */
    public void paySalary(UUID uuid) {
        Player p = plugin.getServer().getPlayer(uuid);
        if (p != null) {
            paySalary(p);
        }
    }

    /** Staggered task action: refreshes one player's job perks, if they are still online. */
    public void applyPerks(UUID uuid) {
        Player p = plugin.getServer().getPlayer(uuid);
        if (p != null) {
            applyPerks(p);
        }
    }

    /** Pays one player the salary of their active jobs when they worked during the last interval. */
    public void paySalary(Player p) {
        if (handedOver || !cfg().getBoolean("salary.enabled", true)) {
            return;
        }
        long window = Math.max(1, cfg().getLong("salary.interval-minutes", 15)) * 60_000L;
        boolean requireActivity = cfg().getBoolean("salary.require-activity", true);
        long now = System.currentTimeMillis();
        PlayerJobs d = cache.get(p.getUniqueId());
        if (d == null || d.activeCount() == 0 || !countsFor(p)) {
            return;
        }
        Long last = lastAction.get(p.getUniqueId());
        if (requireActivity && (last == null || now - last > window)) {
            return;
        }
        rollDay(d);
        boolean stored = salaryOnClaim();
        if (stored && d.salaryIntervals >= Math.max(1, cfg().getInt("salary.stored-max-intervals", 96))) {
            return; // the salary has been waiting for the whole storage time; nothing more is added until it is claimed
        }
        double total = 0;
        for (Job job : activeJobs(p.getUniqueId())) {
            double s = job.salaryAt(d.get(job.id()).level);
            if (s > 0) {
                total += pay(p, d, job, SALARY, s, 0, false);
            }
        }
        if (total > 0) {
            if (stored) {
                d.salaryIntervals++;
                d.salaryDirty = true;
                if (!cfg().getBoolean("salary.quiet-when-stored", false)) {
                    plugin.messages().send(p, "salary.stored", Placeholders.of("money", nexus.economy().format(d.salaryStored)));
                }
            } else {
                plugin.messages().send(p, "salary.paid", Placeholders.of("money", nexus.economy().format(total)));
            }
        }
    }

    /** True when salaries wait to be claimed (the daily checklist or /jobs salary) instead of being paid out directly. */
    public boolean salaryOnClaim() {
        return cfg().getString("salary.delivery", "claim").equalsIgnoreCase("claim");
    }

    /** Salary waiting to be claimed. */
    public double storedSalary(UUID uuid) {
        PlayerJobs d = cache.get(uuid);
        return d == null ? 0 : Math.floor(d.salaryStored * 100) / 100.0;
    }

    /** Pays out the stored salary. Returns the amount paid (0 when there was none or the payment failed). */
    public double claimSalary(Player player, boolean report) {
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null || handedOver) {
            return 0;
        }
        double amount = Math.floor(d.salaryStored * 100) / 100.0;
        if (amount <= 0) {
            if (report) {
                plugin.messages().send(player, "salary.none");
            }
            return 0;
        }
        EconomyResult r = nexus.economy().deposit(player, amount);
        if (!r.success()) {
            plugin.getLogger().warning("Could not pay the stored salary of " + amount + " to " + player.getUniqueId() + ": " + r.error());
            return 0;
        }
        d.salaryStored = Math.max(0, d.salaryStored - amount);
        d.salaryIntervals = 0;
        d.salaryDirty = true;
        save(player.getUniqueId());
        if (report) {
            plugin.messages().send(player, "salary.claimed", Placeholders.of("money", nexus.economy().format(amount)));
        }
        return amount;
    }

    /** Gives the potion effects of the player's jobs (refreshed by a timer). */
    public void applyPerks(Player player) {
        if (handedOver) {
            return;
        }
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null) {
            return;
        }
        int duration = perkTicks();
        for (Job job : activeJobs(player.getUniqueId())) {
            int level = d.get(job.id()).level;
            for (Job.Perk perk : job.perks()) {
                if (level < perk.level()) {
                    continue;
                }
                PotionEffect current = player.getPotionEffect(perk.effect());
                if (current != null && (current.getAmplifier() > perk.amplifier()
                        || (current.getAmplifier() == perk.amplifier() && current.getDuration() > duration))) {
                    continue; // a stronger or longer effect (e.g. a potion) is kept
                }
                player.addPotionEffect(new PotionEffect(perk.effect(), duration, perk.amplifier(), true, false, true));
            }
        }
    }

    public void applyAllPerks() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            applyPerks(p);
        }
    }

    private int perkTicks() {
        return (int) Math.max(100, cfg().getLong("perks.refresh-seconds", 5) * 20 * 3);
    }

    /** Removes effects this job gave (not longer effects, e.g. from potions). */
    private void removePerks(Player player, Job job) {
        int max = perkTicks();
        for (Job.Perk perk : job.perks()) {
            PotionEffect current = player.getPotionEffect(perk.effect());
            if (current != null && current.getAmplifier() == perk.amplifier() && current.getDuration() <= max && current.isAmbient()) {
                player.removePotionEffect(perk.effect());
            }
        }
    }

    /** On disable: removes job effects from online players. */
    public void shutdown() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            for (Job job : activeJobs(p.getUniqueId())) {
                removePerks(p, job);
            }
        }
    }

    // ------------------------------------------------------------------ admin

    /** Sets an online player's level (XP progress back to 0); rewards for skipped levels are not given. */
    public boolean setLevel(Player player, Job job, int level) {
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null) {
            return false;
        }
        PlayerJobs.Entry e = d.getOrCreate(job.id());
        e.level = Math.max(1, Math.min(job.maxLevel(), level));
        e.xp = 0;
        e.dirty = true;
        applyPerks(player);
        return true;
    }

    /** Gives job XP without money or limits (admin). */
    public boolean giveXp(Player player, Job job, double xp) {
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null || xp <= 0) {
            return false;
        }
        PlayerJobs.Entry e = d.getOrCreate(job.id());
        e.dirty = true;
        addXp(player, job, e, xp);
        return true;
    }

    /** Takes XP from the current level's progress (never down a level). Returns the XP taken, or -1 when not loaded. */
    public double takeXp(Player player, Job job, double amount) {
        PlayerJobs d = cache.get(player.getUniqueId());
        if (d == null) {
            return -1;
        }
        PlayerJobs.Entry e = d.getOrCreate(job.id());
        double taken = Math.min(e.xp, Math.max(0, amount));
        e.xp -= taken;
        e.total = Math.max(0, e.total - taken);
        e.dirty = true;
        return taken;
    }

    /** Deletes a player's progress (one job or all), online or offline. Completes on the main thread. */
    public CompletableFuture<Void> reset(UUID uuid, Job job) {
        PlayerJobs d = cache.get(uuid);
        Player online = plugin.getServer().getPlayer(uuid);
        if (d != null) {
            if (job == null) {
                if (online != null) {
                    activeJobs(uuid).forEach(j -> removePerks(online, j));
                }
                d.jobs.clear();
                d.moneyToday = 0;
                d.xpToday = 0;
            } else {
                if (online != null) {
                    removePerks(online, job);
                }
                d.jobs.remove(job.id());
            }
        }
        CompletableFuture<Void> out = new CompletableFuture<>();
        repository.delete(uuid, job == null ? null : job.id()).whenComplete((n, err) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (err != null) {
                        out.completeExceptionally(err);
                    } else {
                        out.complete(null);
                    }
                }));
        return out;
    }

    /** Reloads online players' data after an import (unsaved progress is saved first). */
    public CompletableFuture<Void> reloadOnline() {
        return saveAll().thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            for (Player p : plugin.getServer().getOnlinePlayers()) {
                load(p);
            }
        }));
    }

    // ------------------------------------------------------------------ reading

    public int level(UUID uuid, Job job) {
        PlayerJobs d = cache.get(uuid);
        PlayerJobs.Entry e = d == null ? null : d.get(job.id());
        return e == null ? 1 : e.level;
    }

    public double xp(UUID uuid, Job job) {
        PlayerJobs d = cache.get(uuid);
        PlayerJobs.Entry e = d == null ? null : d.get(job.id());
        return e == null ? 0 : e.xp;
    }

    public boolean isIn(UUID uuid, Job job) {
        PlayerJobs d = cache.get(uuid);
        return d != null && d.isIn(job.id());
    }

    public String percent(Job job, PlayerJobs.Entry e) {
        if (e == null) {
            return "0";
        }
        if (e.level >= job.maxLevel()) {
            return "100";
        }
        return String.valueOf((int) Math.floor(100.0 * e.xp / job.xpFor(e.level)));
    }

    public Placeholders placeholders(Job job, int level) {
        return Placeholders.create().parsed("job", job.name()).add("job_id", job.id()).add("level", level)
                .add("max_level", job.maxLevel());
    }

    public static String format(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(Locale.ROOT, "%.1f", v);
    }

    // ------------------------------------------------------------------ leaderboards

    /** Reads every board from the database in the background. */
    public CompletableFuture<Void> refreshBoards() {
        int size = Math.max(1, cfg().getInt("leaderboards.size", 45));
        List<CompletableFuture<?>> all = new ArrayList<>();
        for (Job j : catalog().all()) {
            all.add(repository.top(j.id(), size).thenAccept(list -> boards.put(j.id(), list)));
        }
        all.add(repository.topEarned(size).thenAccept(list -> boards.put(EARNED, list)));
        all.add(repository.totals().thenAccept(list -> {
            members.clear();
            list.forEach(t -> members.put(t.job(), t.members()));
        }));
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).exceptionally(e -> {
            plugin.getLogger().warning("Could not read job leaderboards: " + e);
            return null;
        });
    }

    /** Members of a job at the last leaderboard refresh. */
    public int members(String job) {
        return members.getOrDefault(job, 0);
    }

    public List<JobRepository.TopEntry> board(String id) {
        return boards.getOrDefault(id, List.of());
    }

    public int cachedRank(UUID uuid, String id) {
        List<JobRepository.TopEntry> b = board(id);
        for (int i = 0; i < b.size(); i++) {
            if (b.get(i).uuid().equals(uuid)) {
                return i + 1;
            }
        }
        return 0;
    }
}
