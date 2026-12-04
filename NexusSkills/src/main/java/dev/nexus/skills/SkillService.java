package dev.nexus.skills;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.skills.event.SkillLevelUpEvent;
import dev.nexus.skills.event.SkillXpGainEvent;
import dev.nexus.skills.hook.AuraSkillsHook;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Skill XP, levels, level rewards, passive bonuses and leaderboards.
 * <p>
 * XP comes only from NexusCore's {@link NexusProgressEvent} (fired once per action, after protection plugins), so an
 * action can't pay twice. When AuraSkills is installed and {@code auraskills.mode} is {@code auto} (default),
 * AuraSkills owns skills: NexusSkills pays no XP, gives no rewards or bonuses, and its menus and placeholders show
 * AuraSkills levels instead.
 * <p>
 * Levels live in memory while a player is online and are written to the database in the background (batched, on
 * quit and on shutdown). Call on the main thread.
 */
public final class SkillService implements Listener {

    private final NexusSkills plugin;
    private final NexusAPI nexus;
    private final SkillRepository repository;
    private final Map<UUID, PlayerSkills> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Double>> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<Location> doubleDrops = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, BossBar> bars = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Integer> barTasks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActionbar = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, List<SkillRepository.TopEntry>> boards = new ConcurrentHashMap<>();
    private final NamespacedKey healthKey;
    private AuraSkillsHook aura;
    private DoubleSupplier random = () -> ThreadLocalRandom.current().nextDouble(100);

    public static final String POWER = "power";

    public SkillService(NexusSkills plugin, NexusAPI nexus, SkillRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
        this.healthKey = new NamespacedKey(plugin, "skill_health");
    }

    // ------------------------------------------------------------------ setup

    /** Checks for AuraSkills again (start-up and reload). */
    public void detectAuraSkills() {
        aura = auraSkillsOff(plugin.settingsFile().getString("auraskills.mode", "auto"))
                ? null : AuraSkillsHook.tryCreate(plugin.getLogger());
        if (aura != null) {
            plugin.getLogger().info("AuraSkills found: it owns skills now. NexusSkills pays no XP, rewards or bonuses"
                    + " and shows AuraSkills levels (auraskills.mode: off in config.yml to ignore AuraSkills).");
        }
    }

    /**
     * True for {@code auraskills.mode: off}. YAML reads an unquoted {@code off} (and {@code no}) as the boolean false,
     * which comes back here as "false", so those spellings count as off too.
     */
    static boolean auraSkillsOff(String mode) {
        if (mode == null) return false;
        String m = mode.trim().toLowerCase(java.util.Locale.ROOT);
        return m.equals("off") || m.equals("false") || m.equals("no");
    }

    /** True when AuraSkills owns skills and NexusSkills only displays its levels. */
    public boolean handedOver() {
        return aura != null;
    }

    /** For tests: a fixed roll in 0..100 for double drops. */
    public void setRandom(DoubleSupplier random) {
        this.random = random;
    }

    private SkillCatalog catalog() {
        return plugin.catalog();
    }

    // ------------------------------------------------------------------ loading and saving

    public CompletableFuture<PlayerSkills> load(Player player) {
        UUID uuid = player.getUniqueId();
        CompletableFuture<PlayerSkills> out = new CompletableFuture<>();
        repository.load(uuid).whenComplete((data, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load skills of " + player.getName() + ": " + error);
                out.completeExceptionally(error);
                return;
            }
            if (!player.isOnline()) {
                out.complete(data);
                return;
            }
            cache.put(uuid, data);
            Map<String, Double> waiting = pending.remove(uuid);
            if (waiting != null) {
                waiting.forEach((skill, xp) -> {
                    Skill s = catalog().get(skill);
                    if (s != null) {
                        addXp(player, s, xp, "PENDING", false);
                    }
                });
            }
            applyHealth(player);
            out.complete(data);
        }));
        return out;
    }

    public PlayerSkills data(UUID uuid) {
        return cache.get(uuid);
    }

    public boolean isLoaded(UUID uuid) {
        return cache.containsKey(uuid);
    }

    /** UUIDs with loaded data (for the staggered autosave). */
    public java.util.List<UUID> loadedPlayers() {
        return java.util.List.copyOf(cache.keySet());
    }

    /** Writes every changed skill of every online player. */
    public CompletableFuture<Void> saveAll() {
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (UUID uuid : new ArrayList<>(cache.keySet())) {
            all.add(save(uuid));
        }
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new));
    }

    public CompletableFuture<Void> save(UUID uuid) {
        PlayerSkills d = cache.get(uuid);
        if (d == null) {
            return CompletableFuture.completedFuture(null);
        }
        Map<String, double[]> rows = new HashMap<>();
        for (Map.Entry<String, PlayerSkills.Entry> e : d.skills.entrySet()) {
            PlayerSkills.Entry en = e.getValue();
            if (en.dirty) {
                rows.put(e.getKey(), new double[]{en.level, en.xp, en.total, en.actions});
                en.dirty = false;
            }
        }
        if (rows.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        if (nexus.database().isClosed()) {
            plugin.getLogger().warning("Could not save skills of " + uuid + ": the database was already closed.");
            return CompletableFuture.completedFuture(null);
        }
        try {
            return repository.save(uuid, rows).exceptionally(err -> {
                plugin.getLogger().warning("Could not save skills of " + uuid + ": " + err);
                return null;
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            plugin.getLogger().warning("Could not save skills of " + uuid + ": the database is shutting down.");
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
        save(uuid);
        cache.remove(uuid);
        pending.remove(uuid);
        lastActionbar.remove(uuid);
        hideBar(event.getPlayer());
    }

    /** On disable: remove health modifiers and boss bars of online players. */
    public void shutdown() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
            if (a != null) {
                a.removeModifier(healthKey);
            }
            hideBar(p);
        }
    }

    // ------------------------------------------------------------------ XP

    @EventHandler(priority = EventPriority.MONITOR)
    public void onProgress(NexusProgressEvent event) {
        if (handedOver()) {
            return;
        }
        Player player = event.player();
        if (!countsFor(player)) {
            return;
        }
        double spawnerFactor = 1;
        if (event.type() == ProgressType.MOB_KILL && event.source() instanceof EntityDeathEvent death
                && death.getEntity().getEntitySpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.SPAWNER) {
            spawnerFactor = Math.max(0, plugin.settingsFile().getDouble("xp.spawner-mob-multiplier", 0.25));
        }
        for (Skill skill : catalog().all()) {
            if (!skill.permission().isEmpty() && !nexus.permissions().has(player, skill.permission())) {
                continue;
            }
            double gained = 0;
            for (ProgressSource src : skill.sources()) {
                gained += src.value("xp") * src.matches(event);
            }
            if (gained <= 0) {
                continue;
            }
            gained *= spawnerFactor;
            if (gained > 0 && addXp(player, skill, gained * multiplier(player), event.type().name(), true)) {
                rollDoubleDrop(player, skill, event);
            }
        }
    }

    private boolean countsFor(Player player) {
        GameMode gm = player.getGameMode();
        if ((gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) && !plugin.settingsFile().getBoolean("xp.count-creative", false)) {
            return false;
        }
        return !plugin.settingsFile().getStringList("xp.disabled-worlds").contains(player.getWorld().getName());
    }

    /** Global multiplier times the player's boost ({@code nexusskills.boost.<percent>} or meta {@code nexusskills-boost}). */
    public double multiplier(Player player) {
        double global = Math.max(0, plugin.settingsFile().getDouble("xp.multiplier", 1));
        int boost = nexus.permissions().getLimit(player, "nexusskills.boost.", "nexusskills-boost", 0);
        if (boost == dev.nexus.core.permission.PermissionService.UNLIMITED) {
            boost = 0;
        }
        return global * (1 + Math.max(0, boost) / 100.0);
    }

    /**
     * Adds XP (after {@link SkillXpGainEvent}) and handles level-ups. Returns true when XP was added. Players whose
     * data is still loading get it once loading finishes.
     */
    public boolean addXp(Player player, Skill skill, double amount, String reason, boolean show) {
        if (amount <= 0 || !Double.isFinite(amount)) {
            return false;
        }
        PlayerSkills d = cache.get(player.getUniqueId());
        if (d == null) {
            pending.computeIfAbsent(player.getUniqueId(), k -> new HashMap<>()).merge(skill.id(), amount, Double::sum);
            return true;
        }
        SkillXpGainEvent event = new SkillXpGainEvent(player, skill.id(), amount, reason);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled() || event.getAmount() <= 0) {
            return false;
        }
        double xp = event.getAmount();
        PlayerSkills.Entry e = d.get(skill.id());
        e.total += xp;
        e.actions++;
        e.dirty = true;
        if (e.level >= skill.maxLevel()) {
            e.xp = 0;
        } else {
            e.xp += xp;
            while (e.level < skill.maxLevel() && e.xp >= skill.xpFor(e.level)) {
                e.xp -= skill.xpFor(e.level);
                e.level++;
                levelUp(player, skill, e.level);
            }
            if (e.level >= skill.maxLevel()) {
                e.xp = 0;
            }
        }
        if (show) {
            showGain(player, skill, xp, e);
        }
        return true;
    }

    private void levelUp(Player player, Skill skill, int level) {
        Placeholders ph = placeholders(skill, level).add("player", player.getName());
        plugin.messages().send(player, "level-up.message", ph);
        int every = plugin.settingsFile().getInt("level-up.broadcast-every", 10);
        if (every > 0 && level % every == 0) {
            plugin.messages().broadcast("level-up.broadcast", ph);
        }
        for (LevelRewards.Entry r : skill.rewards().at(level)) {
            r.bundle().give(nexus, player, RewardBundle.Overflow.DROP, ph);
        }
        applyHealth(player);
        plugin.getServer().getPluginManager().callEvent(new SkillLevelUpEvent(player, skill.id(), level));
    }

    private void showGain(Player player, Skill skill, double xp, PlayerSkills.Entry e) {
        String mode = plugin.settingsFile().getString("display.xp-gain", "actionbar");
        Placeholders ph = placeholders(skill, e.level).add("gained", format(xp)).add("xp", format(e.xp))
                .add("needed", e.level >= skill.maxLevel() ? "-" : String.valueOf(skill.xpFor(e.level)))
                .add("percent", percent(skill, e));
        if ("bossbar".equalsIgnoreCase(mode)) {
            showBar(player, skill, e, ph);
        } else if ("actionbar".equalsIgnoreCase(mode)) {
            long now = System.currentTimeMillis();
            Long last = lastActionbar.get(player.getUniqueId());
            long gap = plugin.settingsFile().getLong("display.actionbar-interval-ms", 250);
            if (last == null || now - last >= gap) {
                lastActionbar.put(player.getUniqueId(), now);
                player.sendActionBar(plugin.messages().get("xp-gain.actionbar", ph, player));
            }
        }
    }

    private void showBar(Player player, Skill skill, PlayerSkills.Entry e, Placeholders ph) {
        float progress = e.level >= skill.maxLevel() ? 1f : (float) Math.max(0, Math.min(1, e.xp / skill.xpFor(e.level)));
        BossBar.Color color;
        try {
            color = BossBar.Color.valueOf(plugin.settingsFile().getString("display.bossbar-color", "PURPLE").toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            color = BossBar.Color.PURPLE;
        }
        UUID uuid = player.getUniqueId();
        BossBar bar = bars.get(uuid);
        var title = plugin.messages().get("xp-gain.bossbar", ph, player);
        if (bar == null) {
            bar = BossBar.bossBar(title, progress, color, BossBar.Overlay.PROGRESS);
            bars.put(uuid, bar);
            player.showBossBar(bar);
        } else {
            bar.name(title);
            bar.progress(progress);
            bar.color(color);
        }
        Integer task = barTasks.remove(uuid);
        if (task != null) {
            plugin.getServer().getScheduler().cancelTask(task);
        }
        long ticks = Math.max(20, plugin.settingsFile().getLong("display.bossbar-seconds", 3) * 20);
        barTasks.put(uuid, plugin.getServer().getScheduler().runTaskLater(plugin, () -> hideBar(player), ticks).getTaskId());
    }

    private void hideBar(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
        Integer task = barTasks.remove(player.getUniqueId());
        if (task != null) {
            plugin.getServer().getScheduler().cancelTask(task);
        }
    }

    // ------------------------------------------------------------------ admin

    /** Sets an online player's level (XP progress back to 0); rewards for skipped levels are not given. */
    public boolean setLevel(Player player, Skill skill, int level) {
        PlayerSkills d = cache.get(player.getUniqueId());
        if (d == null) {
            return false;
        }
        PlayerSkills.Entry e = d.get(skill.id());
        e.level = Math.max(1, Math.min(skill.maxLevel(), level));
        e.xp = 0;
        e.dirty = true;
        applyHealth(player);
        return true;
    }

    /** Takes XP from the current level's progress, never going below 0 or down a level. Returns the XP taken. */
    public double takeXp(Player player, Skill skill, double amount) {
        PlayerSkills d = cache.get(player.getUniqueId());
        if (d == null) {
            return -1;
        }
        PlayerSkills.Entry e = d.get(skill.id());
        double taken = Math.min(e.xp, Math.max(0, amount));
        e.xp -= taken;
        e.total = Math.max(0, e.total - taken);
        e.dirty = true;
        return taken;
    }

    /** Deletes a player's levels (one skill or all), online or offline. Completes on the main thread. */
    public CompletableFuture<Void> reset(UUID uuid, Skill skill) {
        PlayerSkills d = cache.get(uuid);
        if (d != null) {
            if (skill == null) {
                d.skills.clear();
            } else {
                d.skills.remove(skill.id());
            }
        }
        CompletableFuture<Void> out = new CompletableFuture<>();
        repository.delete(uuid, skill == null ? null : skill.id()).whenComplete((n, err) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player online = plugin.getServer().getPlayer(uuid);
                    if (online != null) {
                        applyHealth(online);
                    }
                    if (err != null) {
                        out.completeExceptionally(err);
                    } else {
                        out.complete(null);
                    }
                }));
        return out;
    }

    // ------------------------------------------------------------------ reading levels (AuraSkills aware)

    public int level(UUID uuid, Skill skill) {
        if (aura != null) {
            int lv = aura.level(uuid, skill.auraSkill());
            return lv < 0 ? 0 : lv;
        }
        PlayerSkills d = cache.get(uuid);
        return d == null ? 1 : d.level(skill.id());
    }

    public double xp(UUID uuid, Skill skill) {
        if (aura != null) {
            return Math.max(0, aura.xp(uuid, skill.auraSkill()));
        }
        PlayerSkills d = cache.get(uuid);
        PlayerSkills.Entry e = d == null ? null : d.peek(skill.id());
        return e == null ? 0 : e.xp;
    }

    public int powerLevel(UUID uuid) {
        int sum = 0;
        for (Skill s : catalog().all()) {
            sum += level(uuid, s);
        }
        return sum;
    }

    public String percent(Skill skill, PlayerSkills.Entry e) {
        if (e.level >= skill.maxLevel()) {
            return "100";
        }
        return String.valueOf((int) Math.floor(100.0 * e.xp / skill.xpFor(e.level)));
    }

    public Placeholders placeholders(Skill skill, int level) {
        return Placeholders.create().parsed("skill", skill.name()).add("skill_id", skill.id()).add("level", level)
                .add("max_level", skill.maxLevel());
    }

    public static String format(double v) {
        return v == Math.floor(v) && Math.abs(v) < 1e12 ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    // ------------------------------------------------------------------ bonuses

    /** Sum of one bonus over all skills for this player (0 when AuraSkills owns skills). */
    public double bonus(Player player, BonusType type) {
        if (handedOver()) {
            return 0;
        }
        PlayerSkills d = cache.get(player.getUniqueId());
        if (d == null) {
            return 0;
        }
        double sum = 0;
        for (Skill s : catalog().all()) {
            Skill.Bonus b = s.bonus(type);
            if (b != null) {
                sum += b.value(d.level(s.id()));
            }
        }
        return sum;
    }

    private void rollDoubleDrop(Player player, Skill skill, NexusProgressEvent event) {
        if (event.type() != ProgressType.BLOCK_BREAK && event.type() != ProgressType.HARVEST && event.type() != ProgressType.FISH) {
            return;
        }
        if (event.playerPlaced()) {
            return;
        }
        Skill.Bonus b = skill.bonus(BonusType.DOUBLE_DROPS);
        PlayerSkills d = cache.get(player.getUniqueId());
        if (b == null || d == null) {
            return;
        }
        double chance = b.value(d.level(skill.id()));
        if (chance <= 0 || random.getAsDouble() >= chance) {
            return;
        }
        if (event.type() == ProgressType.FISH) {
            if (event.source() instanceof PlayerFishEvent fish && fish.getCaught() instanceof Item item) {
                ItemStack stack = item.getItemStack();
                int doubled = Math.min(stack.getMaxStackSize(), stack.getAmount() * 2);
                item.setItemStack(stack.asQuantity(doubled));
                plugin.messages().send(player, "bonus.double-drop", placeholders(skill, d.level(skill.id())));
            }
            return;
        }
        if (event.location() != null) {
            doubleDrops.add(event.location().toBlockLocation());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrops(BlockDropItemEvent event) {
        if (doubleDrops.isEmpty() || !doubleDrops.remove(event.getBlock().getLocation())) {
            return;
        }
        for (Item item : event.getItems()) {
            ItemStack stack = item.getItemStack();
            int total = stack.getAmount() * 2;
            int max = stack.getMaxStackSize();
            item.setItemStack(stack.asQuantity(Math.min(max, total)));
            int extra = total - Math.min(max, total);
            if (extra > 0) {
                item.getWorld().dropItemNaturally(item.getLocation(), stack.asQuantity(extra));
            }
        }
    }

    /** Clears double-drop marks whose block never dropped anything (e.g. broken with the wrong tool). */
    public void clearDoubleDrops() {
        doubleDrops.clear();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (handedOver()) {
            return;
        }
        Entity damager = event.getDamager();
        Player attacker = null;
        BonusType type = null;
        if (damager instanceof Player p && (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)) {
            attacker = p;
            type = BonusType.MELEE_DAMAGE;
        } else if (damager instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player p) {
            attacker = p;
            type = BonusType.BOW_DAMAGE;
        }
        if (attacker != null && attacker != event.getEntity() && (!(event.getEntity() instanceof Player)
                || plugin.settingsFile().getBoolean("bonuses.apply-in-pvp", true))) {
            double pct = bonus(attacker, type);
            if (pct > 0) {
                event.setDamage(event.getDamage() * (1 + pct / 100.0));
            }
        }
        if (event.getEntity() instanceof Player victim && damager != victim && (damager instanceof LivingEntity
                || damager instanceof org.bukkit.entity.Projectile)) {
            boolean pvp = damager instanceof Player || damager instanceof org.bukkit.entity.Projectile proj
                    && proj.getShooter() instanceof Player;
            if (pvp && !plugin.settingsFile().getBoolean("bonuses.apply-in-pvp", true)) {
                return;
            }
            double pct = Math.min(bonus(victim, BonusType.DAMAGE_REDUCTION),
                    Math.max(0, plugin.settingsFile().getDouble("bonuses.max-damage-reduction", 60)));
            if (pct > 0) {
                event.setDamage(event.getDamage() * (1 - pct / 100.0));
            }
        }
    }

    /** Applies the MAX_HEALTH bonus as a transient attribute modifier (never saved into the player file). */
    public void applyHealth(Player player) {
        AttributeInstance a = player.getAttribute(Attribute.MAX_HEALTH);
        if (a == null) {
            return;
        }
        a.removeModifier(healthKey);
        double hp = bonus(player, BonusType.MAX_HEALTH);
        if (hp > 0) {
            a.addTransientModifier(new AttributeModifier(healthKey, hp, AttributeModifier.Operation.ADD_NUMBER));
        }
        if (player.getHealth() > a.getValue()) {
            player.setHealth(a.getValue());
        }
    }

    // ------------------------------------------------------------------ leaderboards

    /** Reads every board from the database in the background. */
    public CompletableFuture<Void> refreshBoards() {
        if (handedOver()) {
            boards.clear(); // AuraSkills keeps its own leaderboards; Nexus rows would be out of date
            return CompletableFuture.completedFuture(null);
        }
        int size = Math.max(1, plugin.settingsFile().getInt("leaderboards.size", 45));
        List<CompletableFuture<?>> all = new ArrayList<>();
        for (Skill s : catalog().all()) {
            all.add(repository.top(s.id(), size).thenAccept(list -> boards.put(s.id(), list)));
        }
        all.add(repository.topPower(catalog().ids(), size).thenAccept(list -> boards.put(POWER, list)));
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).exceptionally(e -> {
            plugin.getLogger().warning("Could not read skill leaderboards: " + e);
            return null;
        });
    }

    /** Cached board ({@link #POWER} for power level); empty until the first refresh. */
    public List<SkillRepository.TopEntry> board(String id) {
        return boards.getOrDefault(id, List.of());
    }

    /** 1-based position on a cached board, or 0 when not on it. */
    public int cachedRank(UUID uuid, String id) {
        List<SkillRepository.TopEntry> b = board(id);
        for (int i = 0; i < b.size(); i++) {
            if (b.get(i).uuid().equals(uuid)) {
                return i + 1;
            }
        }
        return 0;
    }

    public SkillRepository repository() {
        return repository;
    }
}
