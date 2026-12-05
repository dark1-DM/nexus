package dev.nexus.quests;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.util.Formula;
import dev.nexus.quests.event.QuestAcceptEvent;
import dev.nexus.quests.event.QuestCompleteEvent;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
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
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;

/** Quest assignment, progress tracking, completion and rewards. Progress is saved in batches. */
public final class QuestService implements Listener {

    public static final String PERMANENT = "P";
    public static final String REPEATABLE = "R";

    private final NexusQuests plugin;
    private final NexusAPI nexus;
    private final QuestRepository repository;
    private final Map<UUID, PlayerQuests> cache = new ConcurrentHashMap<>();
    private LongSupplier clock = System::currentTimeMillis;
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private final Map<UUID, BukkitTask> barTimers = new HashMap<>();
    private Formula levelFormula;

    public QuestService(NexusQuests plugin, NexusAPI nexus, QuestRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
    }

    public QuestRepository repository() {
        return repository;
    }

    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    // ---------------------------------------------------------------- periods

    private ZoneId zone() {
        String tz = plugin.settingsFile().getString("reset.timezone", "server");
        try {
            return tz.equalsIgnoreCase("server") ? ZoneId.systemDefault() : ZoneId.of(tz);
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private LocalDate today() {
        return LocalDate.ofInstant(Instant.ofEpochMilli(clock.getAsLong()), zone());
    }

    public String dailyKey() {
        return "D" + today();
    }

    public String weeklyKey() {
        DayOfWeek start;
        try {
            start = DayOfWeek.valueOf(plugin.settingsFile().getString("reset.week-starts-on", "MONDAY").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            start = DayOfWeek.MONDAY;
        }
        return "W" + today().with(TemporalAdjusters.previousOrSame(start));
    }

    public String periodOf(QuestCategory c, PlayerQuests d) {
        return switch (c) {
            case DAILY -> d.dailyKey;
            case WEEKLY -> d.weeklyKey;
            case PERMANENT, STORY -> PERMANENT;
            case REPEATABLE -> REPEATABLE;
        };
    }

    /** Milliseconds until daily (or weekly) quests reset. */
    public long untilReset(QuestCategory c) {
        LocalDate next = c == QuestCategory.WEEKLY
                ? LocalDate.parse(weeklyKey().substring(1)).plusWeeks(1) : today().plusDays(1);
        return Math.max(0, next.atStartOfDay(zone()).toInstant().toEpochMilli() - clock.getAsLong());
    }

    // ---------------------------------------------------------------- loading

    public CompletableFuture<PlayerQuests> load(UUID uuid) {
        PlayerQuests cached = cache.get(uuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(ensureCurrent(uuid, cached));
        }
        String dk = dailyKey();
        String wk = weeklyKey();
        CompletableFuture<PlayerQuests> result = new CompletableFuture<>();
        repository.loadAll(uuid, List.of(dk, wk, PERMANENT, REPEATABLE)).whenComplete((loaded, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        plugin.getLogger().warning("Could not load quests of " + uuid + ": " + error);
                        result.completeExceptionally(error);
                        return;
                    }
                    PlayerQuests d = new PlayerQuests();
                    d.dailyKey = dk;
                    d.weeklyKey = wk;
                    d.xp = loaded.xp();
                    for (QuestRepository.StatRow st : loaded.stats()) {
                        PlayerQuests.Stat stat = d.stat(st.quest());
                        stat.completions = st.completions();
                        stat.lastCompleted = st.lastCompleted();
                    }
                    for (QuestRepository.Row r : loaded.rows()) {
                        Quest q = plugin.catalog().get(r.quest());
                        if (q == null) {
                            continue;
                        }
                        d.progress.put(PlayerQuests.key(q.id(), r.period()), new QuestProgress(q.id(), r.period(),
                                QuestProgress.parseCounts(r.progress(), q.objectives().size()), r.completed(), r.claimed()));
                        if (r.period().equals(dk) && q.category() == QuestCategory.DAILY) {
                            d.daily.add(q.id());
                        } else if (r.period().equals(wk) && q.category() == QuestCategory.WEEKLY) {
                            d.weekly.add(q.id());
                        }
                    }
                    PlayerQuests existing = cache.putIfAbsent(uuid, d);
                    PlayerQuests used = existing != null ? existing : d;
                    assignMissing(uuid, used);
                    result.complete(used);
                    Player online = plugin.getServer().getPlayer(uuid);
                    if (online != null && existing == null) {
                        updateCollect(online);
                        if (hasVisitObjectives()) {
                            checkVisit(online); // joined inside a VISIT area
                        }
                        int claimable = claimable(online);
                        if (claimable > 0 && plugin.settingsFile().getBoolean("notify.join-reminder", true)) {
                            plugin.messages().send(online, "quest.reminder", Placeholders.of("count", claimable));
                        }
                    }
                }));
        return result;
    }

    public PlayerQuests data(UUID uuid) {
        PlayerQuests d = cache.get(uuid);
        return d == null ? null : ensureCurrent(uuid, d);
    }

    /** Starts new daily/weekly periods when the day or week changed while the player was online. */
    private PlayerQuests ensureCurrent(UUID uuid, PlayerQuests d) {
        String dk = dailyKey();
        String wk = weeklyKey();
        boolean changed = false;
        if (!dk.equals(d.dailyKey)) {
            flush(uuid, d);
            d.progress.values().removeIf(p -> p.period().equals(d.dailyKey));
            d.dailyKey = dk;
            d.daily.clear();
            changed = true;
        }
        if (!wk.equals(d.weeklyKey)) {
            flush(uuid, d);
            d.progress.values().removeIf(p -> p.period().equals(d.weeklyKey));
            d.weeklyKey = wk;
            d.weekly.clear();
            changed = true;
        }
        if (changed) {
            assignMissing(uuid, d);
            Player p = plugin.getServer().getPlayer(uuid);
            if (p != null) {
                plugin.messages().send(p, "quest.new-period");
            }
        }
        return d;
    }

    /** Picks daily and weekly quests for a period that has none yet (weighted random, no repeats). */
    private void assignMissing(UUID uuid, PlayerQuests d) {
        Player player = plugin.getServer().getPlayer(uuid);
        assign(player, d, QuestCategory.DAILY, d.daily, plugin.settingsFile().getInt("daily.count", 3));
        assign(player, d, QuestCategory.WEEKLY, d.weekly, plugin.settingsFile().getInt("weekly.count", 2));
        sortByCatalog(d.daily);
        sortByCatalog(d.weekly);
        flush(uuid, d);
    }

    /** Keeps assigned quests in quests.yml order, so menus show them the same way after a relog or restart. */
    private void sortByCatalog(List<String> ids) {
        List<String> order = plugin.catalog().all().stream().map(Quest::id).toList();
        ids.sort(java.util.Comparator.comparingInt(id -> {
            int i = order.indexOf(id);
            return i < 0 ? Integer.MAX_VALUE : i;
        }));
    }

    private void assign(Player player, PlayerQuests d, QuestCategory c, List<String> into, int count) {
        if (!into.isEmpty()) {
            return;
        }
        List<Quest> pool = new ArrayList<>();
        for (Quest q : plugin.catalog().of(c)) {
            if (player == null ? q.permission().isEmpty() && q.minLevel() <= 0 : unlocked(player, d, q)) {
                pool.add(q);
            }
        }
        String period = periodOf(c, d);
        int n = count <= 0 ? pool.size() : Math.min(count, pool.size());
        for (int i = 0; i < n; i++) {
            int total = pool.stream().mapToInt(Quest::weight).sum();
            int roll = ThreadLocalRandom.current().nextInt(total);
            Quest picked = pool.get(pool.size() - 1);
            for (Quest q : pool) {
                roll -= q.weight();
                if (roll < 0) {
                    picked = q;
                    break;
                }
            }
            pool.remove(picked);
            into.add(picked.id());
            d.progress.put(PlayerQuests.key(picked.id(), period), QuestProgress.fresh(picked, period));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        PlayerQuests d = cache.remove(uuid);
        if (d != null) {
            flush(uuid, d);
        }
        hideBar(event.getPlayer());
    }

    private QuestRepository.Batch takeBatch(UUID uuid, PlayerQuests d) {
        List<QuestProgress> dirty = d.dirty();
        Map<String, PlayerQuests.Stat> stats = new HashMap<>();
        d.stats.forEach((q, st) -> {
            if (st.dirty) {
                stats.put(q, st);
            }
        });
        Long xp = d.xpDirty ? d.xp : null;
        QuestRepository.Batch batch = QuestRepository.batch(uuid, dirty, stats, xp);
        dirty.forEach(QuestProgress::clean);
        stats.values().forEach(st -> st.dirty = false);
        d.xpDirty = false;
        return batch;
    }

    /** Writes changed progress, completions and XP in the background. */
    public void flush(UUID uuid, PlayerQuests d) {
        List<QuestProgress> dirty = d.dirty();
        List<PlayerQuests.Stat> dirtyStats = d.stats.values().stream().filter(st -> st.dirty).toList();
        boolean xpDirty = d.xpDirty;
        QuestRepository.Batch batch = takeBatch(uuid, d);
        if (batch.isEmpty()) {
            return;
        }
        repository.saveAsync(uuid, batch).exceptionally(e -> {
            plugin.getLogger().warning("Could not save quest progress of " + uuid + ": " + e);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                dirty.forEach(QuestProgress::markDirty);
                dirtyStats.forEach(st -> st.dirty = true);
                d.xpDirty |= xpDirty;
            });
            return null;
        });
    }

    /** UUIDs with loaded data (for the staggered autosave). */
    public java.util.List<UUID> loadedPlayers() {
        return java.util.List.copyOf(cache.keySet());
    }

    /** Writes one player's changed progress in the background (staggered autosave). */
    public void flush(UUID uuid) {
        PlayerQuests d = cache.get(uuid);
        if (d != null) {
            flush(uuid, d);
        }
    }

    public void flushAll() {
        cache.forEach(this::flush);
    }

    /** Blocking save of everything (plugin shutdown). */
    public void saveAllNow() {
        cache.forEach((uuid, d) -> {
            QuestRepository.Batch batch = takeBatch(uuid, d);
            if (batch.isEmpty()) {
                return;
            }
            try {
                repository.saveNow(uuid, batch);
            } catch (SQLException e) {
                plugin.getLogger().warning("Could not save quest progress of " + uuid + ": " + e);
            }
        });
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            hideBar(p);
        }
    }

    // ---------------------------------------------------------------- state

    /**
     * Quests the player has in a category right now: assigned daily/weekly quests; unlocked story, repeatable and
     * permanent quests (ones that must be accepted only once accepted). Repeatable quests start over here once their
     * cooldown has passed.
     */
    public List<Quest> active(Player player, QuestCategory c) {
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return List.of();
        }
        if (c == QuestCategory.DAILY || c == QuestCategory.WEEKLY) {
            return d.assigned(c).stream().map(plugin.catalog()::get).filter(q -> q != null).toList();
        }
        List<Quest> out = new ArrayList<>();
        for (Quest q : plugin.catalog().of(c)) {
            if (q.needsAccept() ? accepted(d, q) : unlocked(player, d, q)) {
                if (c == QuestCategory.REPEATABLE) {
                    if (!restartIfReady(d, q)) {
                        continue; // done as often as allowed
                    }
                }
                out.add(q);
            }
        }
        return out;
    }

    /** Quests in a category the player could accept now (accept-type quests that are unlocked and not taken). */
    public List<Quest> available(Player player, QuestCategory c) {
        PlayerQuests d = data(player.getUniqueId());
        List<Quest> out = new ArrayList<>();
        if (d == null) {
            return out;
        }
        for (Quest q : plugin.catalog().of(c)) {
            if (q.needsAccept() && canAccept(player, d, q) == null) {
                out.add(q);
            }
        }
        return out;
    }

    /** Locked quests of a category (to show what comes next). */
    public List<Quest> locked(Player player, QuestCategory c) {
        PlayerQuests d = data(player.getUniqueId());
        List<Quest> out = new ArrayList<>();
        if (d == null || c == QuestCategory.DAILY || c == QuestCategory.WEEKLY) {
            return out;
        }
        for (Quest q : plugin.catalog().of(c)) {
            if (!unlocked(player, d, q) && (q.permission().isEmpty() || nexus.permissions().has(player, q.permission()))) {
                out.add(q);
            }
        }
        return out;
    }

    public boolean accepted(PlayerQuests d, Quest q) {
        return d.get(q.id(), periodOf(q.category(), d)) != null;
    }

    /** Has this quest ever been completed (any period)? */
    public boolean everCompleted(PlayerQuests d, String quest) {
        if (d.completions(quest) > 0) {
            return true;
        }
        QuestProgress p = d.get(quest, PERMANENT);
        return p != null && p.isCompleted();
    }

    /** Permission, quest level and required quests done. */
    public boolean unlocked(Player player, PlayerQuests d, Quest q) {
        if (!q.permission().isEmpty() && !nexus.permissions().has(player, q.permission())) {
            return false;
        }
        if (q.minLevel() > 0 && level(d) < q.minLevel()) {
            return false;
        }
        for (String req : q.requires()) {
            if (!everCompleted(d, req)) {
                return false;
            }
        }
        return true;
    }

    /** Milliseconds until a repeatable quest can be done again (0 = now). */
    public long cooldownLeft(PlayerQuests d, Quest q) {
        if (q.cooldownSeconds() <= 0 || d.lastCompleted(q.id()) <= 0) {
            return 0;
        }
        return Math.max(0, d.lastCompleted(q.id()) + q.cooldownSeconds() * 1000 - clock.getAsLong());
    }

    private boolean maxedOut(PlayerQuests d, Quest q) {
        return q.maxCompletions() > 0 && d.completions(q.id()) >= q.maxCompletions();
    }

    /** Starts a claimed repeatable quest over when its cooldown has passed. False when it can't be done again. */
    private boolean restartIfReady(PlayerQuests d, Quest q) {
        QuestProgress p = d.get(q.id(), REPEATABLE);
        if (p == null || !p.isClaimed()) {
            return true;
        }
        if (maxedOut(d, q)) {
            return false;
        }
        if (cooldownLeft(d, q) > 0) {
            return true; // shown as claimed, with the time left
        }
        p.restart();
        return true;
    }

    /** Why a quest can't be accepted, or null when it can. */
    private QuestResult canAccept(Player player, PlayerQuests d, Quest q) {
        if (!unlocked(player, d, q)) {
            return QuestResult.LOCKED;
        }
        if (accepted(d, q)) {
            QuestProgress p = d.get(q.id(), periodOf(q.category(), d));
            if (q.category() == QuestCategory.REPEATABLE && p.isClaimed()) {
                if (maxedOut(d, q)) {
                    return QuestResult.ALREADY_CLAIMED;
                }
                return cooldownLeft(d, q) > 0 ? QuestResult.COOLDOWN : null;
            }
            return p.isClaimed() ? QuestResult.ALREADY_CLAIMED : QuestResult.ALREADY_ACTIVE;
        }
        if (q.category().once() && everCompleted(d, q.id())) {
            return QuestResult.ALREADY_CLAIMED;
        }
        if (q.category() == QuestCategory.REPEATABLE) {
            if (maxedOut(d, q)) {
                return QuestResult.ALREADY_CLAIMED;
            }
            if (cooldownLeft(d, q) > 0) {
                return QuestResult.COOLDOWN;
            }
        }
        return null;
    }

    /** Takes on a quest that must be accepted. {@code atNpc}: accepted at one of the quest's NPCs. */
    public QuestResult accept(Player player, Quest q, boolean atNpc, boolean report) {
        PlayerQuests d = data(player.getUniqueId());
        QuestResult r;
        if (d == null) {
            r = QuestResult.NOT_LOADED;
        } else if (!q.needsAccept()) {
            r = QuestResult.ALREADY_ACTIVE;
        } else if (q.hasNpc() && !atNpc && !plugin.settingsFile().getBoolean("npcs.accept-anywhere", false)) {
            r = QuestResult.AT_NPC;
        } else {
            r = canAccept(player, d, q);
            if (r == null) {
                QuestAcceptEvent event = new QuestAcceptEvent(player, q);
                plugin.getServer().getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    return QuestResult.LOCKED;
                }
                String period = periodOf(q.category(), d);
                QuestProgress existing = d.get(q.id(), period);
                if (existing != null) {
                    existing.restart();
                } else {
                    d.progress.put(PlayerQuests.key(q.id(), period), QuestProgress.fresh(q, period));
                }
                flush(player.getUniqueId(), d);
                r = QuestResult.ACCEPTED;
                updateCollect(player);
            }
        }
        if (report) {
            send(player, r, q, d);
        }
        return r;
    }

    /** Gives up an accepted quest that isn't completed yet; its progress is removed. */
    public QuestResult abandon(Player player, Quest q, boolean report) {
        PlayerQuests d = data(player.getUniqueId());
        QuestResult r;
        if (d == null) {
            r = QuestResult.NOT_LOADED;
        } else if (!q.needsAccept() || !accepted(d, q)) {
            r = QuestResult.NOT_ACTIVE;
        } else {
            String period = periodOf(q.category(), d);
            QuestProgress p = d.get(q.id(), period);
            if (p.isCompleted()) {
                r = QuestResult.ALREADY_CLAIMED;
            } else {
                d.progress.remove(PlayerQuests.key(q.id(), period));
                repository.deleteRow(player.getUniqueId(), q.id(), period);
                r = QuestResult.ABANDONED;
            }
        }
        if (report) {
            send(player, r, q, d);
        }
        return r;
    }

    private void send(Player player, QuestResult r, Quest q, PlayerQuests d) {
        Placeholders ph = placeholders(q);
        if (r == QuestResult.COOLDOWN && d != null) {
            ph.add("time", nexus.time().formatMillis(cooldownLeft(d, q)));
        }
        if (r == QuestResult.LOCKED) {
            ph.add("level", q.minLevel());
        }
        plugin.messages().send(player, r.messageKey(), ph);
        boolean good = r == QuestResult.CLAIMED || r == QuestResult.ACCEPTED || r == QuestResult.ABANDONED;
        nexus.sounds().play(player, plugin.settingsFile().getString(good ? "sounds.claim" : "sounds.error", good ? "success" : "error"));
    }

    /** Progress of a quest in its current period (created when missing). */
    public QuestProgress progress(PlayerQuests d, Quest q) {
        String period = periodOf(q.category(), d);
        return d.progress.computeIfAbsent(PlayerQuests.key(q.id(), period), k -> QuestProgress.fresh(q, period));
    }

    // ---------------------------------------------------------------- tracking

    private boolean tracking(Player player) {
        if (player.getGameMode() == GameMode.CREATIVE && plugin.settingsFile().getBoolean("tracking.ignore-creative", true)) {
            return false;
        }
        return plugin.settingsFile().getStringList("tracking.disabled-worlds").stream()
                .noneMatch(w -> w.equalsIgnoreCase(player.getWorld().getName()));
    }

    /** Called by the listener: adds {@code amount} to every matching objective of the player's active quests. */
    public void track(Player player, ObjectiveType type, String target, int amount) {
        if (amount <= 0 || !tracking(player)) {
            return;
        }
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return;
        }
        for (QuestCategory c : QuestCategory.values()) {
            for (Quest q : active(player, c)) {
                QuestProgress p = progress(d, q);
                if (p.isCompleted()) {
                    continue;
                }
                boolean changed = false;
                for (int i = 0; i < q.objectives().size(); i++) {
                    Objective o = q.objectives().get(i);
                    if (o.matches(type, target) && p.add(i, amount, o.amount())) {
                        changed = true;
                        showProgress(player, q, o, p.count(i));
                    }
                }
                if (changed && isDone(q, p)) {
                    complete(player, d, q, p);
                }
            }
        }
    }

    private void showProgress(Player player, Quest q, Objective o, int current) {
        Placeholders ph = placeholders(q).add("current", current).add("amount", o.amount()).parsed("objective", objectiveText(o));
        if (plugin.settingsFile().getBoolean("notify.progress-actionbar", true)) {
            player.sendActionBar(plugin.messages().get("quest.progress", ph, player));
        }
        if (plugin.settingsFile().getBoolean("notify.bossbar.enabled", false)) {
            BossBar bar = bars.computeIfAbsent(player.getUniqueId(), k -> BossBar.bossBar(net.kyori.adventure.text.Component.empty(),
                    0f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS));
            bar.name(plugin.messages().get("quest.bossbar", ph, player));
            bar.progress(Math.max(0f, Math.min(1f, (float) current / Math.max(1, o.amount()))));
            try {
                bar.color(BossBar.Color.valueOf(plugin.settingsFile().getString("notify.bossbar.color", "PURPLE").toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                // keep purple
            }
            player.showBossBar(bar);
            BukkitTask old = barTimers.remove(player.getUniqueId());
            if (old != null) {
                old.cancel();
            }
            long ticks = Math.max(20, plugin.settingsFile().getLong("notify.bossbar.seconds", 5) * 20);
            barTimers.put(player.getUniqueId(), plugin.getServer().getScheduler().runTaskLater(plugin, () -> hideBar(player), ticks));
        }
    }

    private void hideBar(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
        BukkitTask t = barTimers.remove(player.getUniqueId());
        if (t != null) {
            t.cancel();
        }
    }

    /** Marks a quest completed: counts it, gives quest XP, tells the player and other plugins. */
    private void complete(Player player, PlayerQuests d, Quest q, QuestProgress p) {
        p.markCompleted();
        PlayerQuests.Stat st = d.stat(q.id());
        st.completions++;
        st.lastCompleted = clock.getAsLong();
        st.dirty = true;
        List<Quest> lockedBefore = new ArrayList<>();
        for (Quest other : plugin.catalog().all()) {
            if (other.requires().contains(q.id()) && !unlocked(player, d, other)) {
                lockedBefore.add(other);
            }
        }
        addXp(player, d, q.questXp());
        plugin.messages().send(player, q.turnInAtNpc() ? "quest.completed-npc" : "quest.completed", placeholders(q));
        nexus.sounds().play(player, plugin.settingsFile().getString("sounds.complete", "success"));
        plugin.getServer().getPluginManager().callEvent(new QuestCompleteEvent(player, q));
        for (Quest other : lockedBefore) {
            if (unlocked(player, d, other) && !other.category().equals(QuestCategory.DAILY) && !other.category().equals(QuestCategory.WEEKLY)
                    && !q.next().equals(other.id())) {
                plugin.messages().send(player, "quest.unlocked", placeholders(other));
            }
        }
        if (plugin.settingsFile().getBoolean("rewards.auto-claim", false) && !q.turnInAtNpc()) {
            claim(player, q, true);
        }
        track(player, ObjectiveType.COMPLETE, q.id(), 1);
    }

    /** COLLECT objectives: counts matching items in the inventory now. Called after pickups and inventory changes. */
    public void updateCollect(Player player) {
        PlayerQuests d = data(player.getUniqueId());
        if (d == null || !tracking(player)) {
            return;
        }
        for (QuestCategory c : QuestCategory.values()) {
            for (Quest q : active(player, c)) {
                QuestProgress p = progress(d, q);
                if (p.isCompleted()) {
                    continue;
                }
                boolean changed = false;
                for (int i = 0; i < q.objectives().size(); i++) {
                    Objective o = q.objectives().get(i);
                    if (o.type() == ObjectiveType.COLLECT) {
                        int have = Math.min(o.amount(), countItems(player, o));
                        if (p.set(i, have)) {
                            changed = true;
                            showProgress(player, q, o, have);
                        }
                    }
                }
                if (changed && isDone(q, p)) {
                    complete(player, d, q, p);
                }
            }
        }
    }

    private boolean collects(Objective o, ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        String ref = nexus.customItems().identify(stack);
        if (ref != null) {
            return o.targets().stream().anyMatch(t -> t.equalsIgnoreCase(ref));
        }
        return o.filter().matches(stack.getType().name());
    }

    int countItems(Player player, Objective o) {
        int n = 0;
        for (ItemStack s : player.getInventory().getStorageContents()) {
            if (collects(o, s)) {
                n += s.getAmount();
            }
        }
        return n;
    }

    private void takeItems(Player player, Objective o) {
        int left = o.amount();
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            if (collects(o, contents[i])) {
                int take = Math.min(left, contents[i].getAmount());
                contents[i].setAmount(contents[i].getAmount() - take);
                left -= take;
            }
        }
        player.getInventory().setStorageContents(contents);
    }

    /** True when any quest has a VISIT objective (so moves are only checked when needed). */
    public boolean hasVisitObjectives() {
        return plugin.catalog().hasVisits();
    }

    /** VISIT objectives: the player reached the place. */
    public void checkVisit(Player player) {
        if (player.getWorld() == null) {
            return;
        }
        // Only the places of the player's world are looked at (indexed in the catalog); most moves end here.
        java.util.Map<Quest, java.util.List<Integer>> hits = new java.util.LinkedHashMap<>();
        org.bukkit.Location at = player.getLocation();
        for (QuestCatalog.VisitSpot spot : plugin.catalog().visitsIn(player.getWorld().getName())) {
            if (spot.area().contains(at)) {
                hits.computeIfAbsent(spot.quest(), k -> new ArrayList<>()).add(spot.index());
            }
        }
        if (hits.isEmpty()) {
            return;
        }
        PlayerQuests d = data(player.getUniqueId());
        if (d == null || !tracking(player)) {
            return;
        }
        for (QuestCategory c : QuestCategory.values()) {
            for (Quest q : active(player, c)) {
                java.util.List<Integer> indexes = hits.get(q);
                if (indexes == null) {
                    continue;
                }
                QuestProgress p = progress(d, q);
                if (p.isCompleted()) {
                    continue;
                }
                boolean changed = false;
                for (int i : indexes) {
                    Objective o = q.objectives().get(i);
                    if (p.add(i, 1, 1)) {
                        changed = true;
                        showProgress(player, q, o, 1);
                    }
                }
                if (changed && isDone(q, p)) {
                    complete(player, d, q, p);
                }
            }
        }
    }

    /**
     * The player right-clicked an NPC: NPC objectives count, completed quests of this NPC are handed in (when
     * {@code npcs.auto-turn-in}). Returns the quests this NPC gives that the player can see or accept.
     */
    public List<Quest> interactNpc(Player player, String npcId, String npcName) {
        List<Quest> out = new ArrayList<>();
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return out;
        }
        track(player, ObjectiveType.NPC, npcId, 1);
        if (npcName != null && !npcName.equalsIgnoreCase(npcId)) {
            track(player, ObjectiveType.NPC, npcName, 1);
        }
        for (Quest q : plugin.catalog().all()) {
            if (!q.givenBy(npcId, npcName)) {
                continue;
            }
            boolean active = accepted(d, q) || !q.needsAccept() && active(player, q.category()).contains(q);
            if (active || q.needsAccept() && canAccept(player, d, q) == null
                    || q.needsAccept() && canAccept(player, d, q) == QuestResult.COOLDOWN) {
                out.add(q);
            }
            if (active && plugin.settingsFile().getBoolean("npcs.auto-turn-in", true)) {
                QuestProgress p = d.get(q.id(), periodOf(q.category(), d));
                if (p != null && p.isCompleted() && !p.isClaimed()) {
                    claim(player, q, true, true);
                }
            }
        }
        return out;
    }

    private static boolean isDone(Quest q, QuestProgress p) {
        for (int i = 0; i < q.objectives().size(); i++) {
            if (p.count(i) < q.objectives().get(i).amount()) {
                return false;
            }
        }
        return true;
    }

    public QuestResult claim(Player player, Quest q, boolean report) {
        return claim(player, q, report, false);
    }

    /** Hands over a completed quest's reward. Quests turned in at an NPC need {@code atNpc}. */
    public QuestResult claim(Player player, Quest q, boolean report, boolean atNpc) {
        PlayerQuests d = data(player.getUniqueId());
        QuestResult r;
        if (d == null) {
            r = QuestResult.NOT_LOADED;
        } else if (!active(player, q.category()).contains(q)) {
            r = QuestResult.NOT_ACTIVE;
        } else if (q.turnInAtNpc() && !atNpc && progress(d, q).isCompleted() && !progress(d, q).isClaimed()) {
            r = QuestResult.AT_NPC;
        } else {
            QuestProgress p = progress(d, q);
            if (!p.isCompleted()) {
                r = QuestResult.NOT_COMPLETED;
            } else if (p.isClaimed()) {
                r = QuestResult.ALREADY_CLAIMED;
            } else {
                boolean refuse = !plugin.settingsFile().getString("rewards.when-inventory-full", "refuse").equalsIgnoreCase("drop");
                boolean missing = q.objectives().stream().anyMatch(o -> o.type() == ObjectiveType.COLLECT && o.take()
                        && countItems(player, o) < o.amount());
                if (missing) {
                    r = QuestResult.NOT_COMPLETED;
                } else if (refuse && !q.rewards().fits(player)) {
                    r = QuestResult.NO_SPACE;
                } else {
                    for (Objective o : q.objectives()) {
                        if (o.type() == ObjectiveType.COLLECT && o.take()) {
                            takeItems(player, o);
                        }
                    }
                    q.rewards().give(nexus, player, RewardBundle.Overflow.DROP, placeholders(q));
                    p.markClaimed();
                    flush(player.getUniqueId(), d);
                    r = QuestResult.CLAIMED;
                    Quest next = plugin.catalog().get(q.next());
                    if (next != null) {
                        if (next.needsAccept()) {
                            if (accept(player, next, true, false) == QuestResult.ACCEPTED) {
                                plugin.messages().send(player, "quest.chain-next", placeholders(next));
                            }
                        } else if (unlocked(player, d, next)) {
                            plugin.messages().send(player, "quest.chain-next", placeholders(next));
                        }
                    }
                }
            }
        }
        if (report) {
            send(player, r, q, d);
        }
        return r;
    }

    /** Completed but not claimed quests. */
    public int claimable(Player player) {
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return 0;
        }
        int n = 0;
        for (QuestCategory c : QuestCategory.values()) {
            for (Quest q : active(player, c)) {
                QuestProgress p = d.get(q.id(), periodOf(c, d));
                if (p != null && p.isCompleted() && !p.isClaimed()) {
                    n++;
                }
            }
        }
        return n;
    }

    public int completedCount(Player player, QuestCategory c) {
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return 0;
        }
        int n = 0;
        for (Quest q : active(player, c)) {
            QuestProgress p = d.get(q.id(), periodOf(c, d));
            if (p != null && p.isCompleted()) {
                n++;
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- admin

    public void forceComplete(Player player, Quest q) {
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return;
        }
        if ((q.category() == QuestCategory.DAILY || q.category() == QuestCategory.WEEKLY) && !d.assigned(q.category()).contains(q.id())) {
            (q.category() == QuestCategory.DAILY ? d.daily : d.weekly).add(q.id());
        }
        QuestProgress p = progress(d, q);
        if (p.isCompleted()) {
            return;
        }
        p.complete(q);
        complete(player, d, q, p);
        flush(player.getUniqueId(), d);
    }

    /** New random daily and weekly quests for this period (progress on the old ones is dropped). */
    public CompletableFuture<Void> reroll(Player player) {
        PlayerQuests d = data(player.getUniqueId());
        if (d == null) {
            return CompletableFuture.completedFuture(null);
        }
        Set<String> periods = new HashSet<>(List.of(d.dailyKey, d.weeklyKey));
        d.progress.values().removeIf(p -> periods.contains(p.period()));
        d.daily.clear();
        d.weekly.clear();
        return repository.delete(player.getUniqueId(), null, List.copyOf(periods)).thenRun(() ->
                plugin.getServer().getScheduler().runTask(plugin, () -> assignMissing(player.getUniqueId(), d)));
    }

    public CompletableFuture<Void> reset(UUID uuid, String quest) {
        PlayerQuests d = cache.get(uuid);
        if (d != null) {
            if (quest == null) {
                d.progress.clear();
                d.daily.clear();
                d.weekly.clear();
                d.stats.clear();
                d.xp = 0;
                d.xpDirty = false;
            } else {
                d.progress.values().removeIf(p -> p.quest().equals(quest));
                d.stats.remove(quest);
            }
        }
        return repository.delete(uuid, quest, null).thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (d != null && quest == null) {
                assignMissing(uuid, d);
            }
        }));
    }

    // ---------------------------------------------------------------- levels

    private Formula levelFormula() {
        if (levelFormula == null || !levelFormula.text().equals(plugin.settingsFile().getString("levels.xp-formula", "100 * level"))) {
            levelFormula = Formula.parseOr(plugin.settingsFile().getString("levels.xp-formula", "100 * level"), "100 * level",
                    java.util.Set.of("level"), plugin.getLogger(), "config.yml levels.xp-formula");
        }
        return levelFormula;
    }

    public int maxLevel() {
        return Math.max(1, plugin.settingsFile().getInt("levels.max-level", 100));
    }

    /** Quest XP needed to go from {@code level} to the next. */
    public long xpFor(int level) {
        return Math.max(1, Math.round(levelFormula().eval("level", level)));
    }

    /** The quest level that the player's total quest XP reaches. */
    public int level(PlayerQuests d) {
        int level = 1;
        long left = d.xp;
        while (level < maxLevel() && left >= xpFor(level)) {
            left -= xpFor(level);
            level++;
        }
        return level;
    }

    /** XP into the current level. */
    public long xpInLevel(PlayerQuests d) {
        int level = 1;
        long left = d.xp;
        while (level < maxLevel() && left >= xpFor(level)) {
            left -= xpFor(level);
            level++;
        }
        return left;
    }

    public void addXp(Player player, PlayerQuests d, long amount) {
        if (amount <= 0) {
            return;
        }
        int before = level(d);
        d.xp += amount;
        d.xpDirty = true;
        int after = level(d);
        if (after > before) {
            plugin.messages().send(player, "level.up", Placeholders.of("level", after));
            for (Quest q : plugin.catalog().all()) {
                if (q.minLevel() > before && q.minLevel() <= after && unlocked(player, d, q)
                        && q.category() != QuestCategory.DAILY && q.category() != QuestCategory.WEEKLY) {
                    plugin.messages().send(player, "quest.unlocked", placeholders(q));
                }
            }
        }
    }

    // ---------------------------------------------------------------- text

    public Placeholders placeholders(Quest q) {
        return Placeholders.create().add("quest", q.id()).parsed("quest_name", q.name())
                .parsed("category", plugin.messages().file().getString("categories." + q.category().id(), q.category().id()))
                .parsed("group", q.group().isEmpty() ? "" : plugin.settingsFile().getString("groups." + q.group() + ".name", q.group()))
                .add("quest_xp", q.questXp()).add("min_level", q.minLevel());
    }

    /** "Kill 10 zombies" style text: the objective's own description, or one built from messages.yml. */
    public String objectiveText(Objective o) {
        if (!o.description().isBlank()) {
            return o.description();
        }
        String verb = plugin.messages().file().getString("objectives." + o.type().name().toLowerCase(Locale.ROOT),
                o.type().name().toLowerCase(Locale.ROOT));
        String what;
        if (o.type() == ObjectiveType.COMPLETE) {
            what = o.targets().isEmpty() ? plugin.messages().file().getString("objectives.any-quest", "quests")
                    : String.join(", ", o.targets().stream().map(t -> {
                        Quest other = plugin.catalog().get(t);
                        return other == null ? t : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                                .serialize(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(other.name()));
                    }).toList());
        } else if (o.type() == ObjectiveType.VISIT) {
            what = o.area().world() + " " + (int) o.area().x() + ", " + (int) o.area().y() + ", " + (int) o.area().z();
        } else {
            what = o.targets().isEmpty() ? plugin.messages().file().getString("objectives.anything", "anything")
                    : String.join(", ", o.targets().stream().map(t -> t.contains(":") ? t.substring(t.indexOf(':') + 1).replace('_', ' ')
                    : t.toLowerCase(Locale.ROOT).replace('_', ' ')).toList());
        }
        return verb.replace("<amount>", String.valueOf(o.amount())).replace("<target>", what);
    }
}
