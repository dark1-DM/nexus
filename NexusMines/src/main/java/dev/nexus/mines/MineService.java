package dev.nexus.mines;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.region.RegionSpec;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Mine areas, sliced resets, tier checks and temporary drop boosts. */
public final class MineService {

    private static final Map<Material, Integer> PICKAXE_TIER = new HashMap<>();

    static {
        PICKAXE_TIER.put(Material.WOODEN_PICKAXE, 0);
        PICKAXE_TIER.put(Material.GOLDEN_PICKAXE, 0);
        PICKAXE_TIER.put(Material.STONE_PICKAXE, 1);
        PICKAXE_TIER.put(Material.COPPER_PICKAXE, 1);
        PICKAXE_TIER.put(Material.IRON_PICKAXE, 2);
        PICKAXE_TIER.put(Material.DIAMOND_PICKAXE, 3);
        PICKAXE_TIER.put(Material.NETHERITE_PICKAXE, 4);
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MineStore store;
    private final MessageBundle messages;
    private final Random random = new Random();
    private final Map<String, Mine> mines = new ConcurrentHashMap<>();
    private final Map<String, ResetJob> jobs = new ConcurrentHashMap<>();
    private final java.util.Set<String> warning = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Location[]> selections = new ConcurrentHashMap<>();
    private volatile Map<String, MineTable> tables;
    private volatile MineSettings settings;
    private BukkitTask secondTask;
    private BukkitTask saveTask;
    private volatile double boostMultiplier = 1.0;
    private volatile long boostUntil;
    private long resets;
    private long ejected;

    private final class ResetJob {
        final Mine mine;
        final MineTable table;
        final Map<Long, Material> overlay = new HashMap<>();
        final long total;
        long next;
        BukkitTask task;

        ResetJob(Mine mine, MineTable table) {
            this.mine = mine;
            this.table = table;
            this.total = mine.volume();
            planVeins();
        }

        private void planVeins() {
            long sx = mine.maxX - mine.minX + 1L;
            long sz = mine.maxZ - mine.minZ + 1L;
            long sy = mine.maxY - mine.minY + 1L;
            for (MineTable.Vein v : table.veins()) {
                double expected = total * v.chance();
                long count = (long) Math.floor(expected) + (random.nextDouble() < expected - Math.floor(expected) ? 1 : 0);
                for (long k = 0; k < count; k++) {
                    long x = random.nextLong(sx);
                    long y = random.nextLong(sy);
                    long z = random.nextLong(sz);
                    int size = v.minSize() + random.nextInt(v.maxSize() - v.minSize() + 1);
                    for (int s = 0; s < size; s++) {
                        overlay.put(x + z * sx + y * sx * sz, v.block());
                        switch (random.nextInt(6)) {
                            case 0 -> x = Math.min(sx - 1, x + 1);
                            case 1 -> x = Math.max(0, x - 1);
                            case 2 -> y = Math.min(sy - 1, y + 1);
                            case 3 -> y = Math.max(0, y - 1);
                            case 4 -> z = Math.min(sz - 1, z + 1);
                            default -> z = Math.max(0, z - 1);
                        }
                    }
                }
            }
        }

        /** Fills up to {@code budget} cells. True when the whole area is done. */
        boolean step(World w, int budget) {
            long sx = mine.maxX - mine.minX + 1L;
            long sz = mine.maxZ - mine.minZ + 1L;
            long end = Math.min(total, next + budget);
            for (; next < end; next++) {
                long x = next % sx;
                long z = (next / sx) % sz;
                long y = next / (sx * sz);
                Material m = overlay.get(next);
                if (m == null) {
                    m = table.pick(random);
                }
                Block b = w.getBlockAt((int) (mine.minX + x), (int) (mine.minY + y), (int) (mine.minZ + z));
                if (b.getType() != m) {
                    b.setType(m, false);
                }
            }
            return next >= total;
        }
    }

    public MineService(Plugin plugin, NexusAPI nexus, MineStore store, MessageBundle messages, Map<String, MineTable> tables, MineSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.tables = tables;
        this.settings = settings;
    }

    public void update(Map<String, MineTable> tables, MineSettings settings) {
        this.tables = tables;
        this.settings = settings;
    }

    public Map<String, MineTable> tables() {
        return tables;
    }

    public MineSettings settings() {
        return settings;
    }

    public MineStore store() {
        return store;
    }

    public Map<String, Mine> mines() {
        return mines;
    }

    public long resets() {
        return resets;
    }

    public long ejected() {
        return ejected;
    }

    public boolean boosted() {
        return boostMultiplier > 1.0 && System.currentTimeMillis() < boostUntil;
    }

    public double boostMultiplier() {
        return boosted() ? boostMultiplier : 1.0;
    }

    public long boostLeftSeconds() {
        return boosted() ? (boostUntil - System.currentTimeMillis()) / 1000 : 0;
    }

    public void boost(double multiplier, int minutes) {
        this.boostMultiplier = Math.max(1.0, multiplier);
        this.boostUntil = System.currentTimeMillis() + minutes * 60_000L;
    }

    // ---- lifecycle

    public void load() throws SQLException {
        for (Mine m : store.loadAll()) {
            mines.put(m.id, m);
        }
    }

    public void start() {
        stop();
        secondTask = Bukkit.getScheduler().runTaskTimer(plugin, this::second, 20L, 20L);
        saveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::saveAll, settings.saveSeconds() * 20L, settings.saveSeconds() * 20L);
        for (Mine m : mines.values()) {
            if (m.resetting) {
                plugin.getLogger().info("Mine " + m.id + " was in the middle of a reset when the server stopped; resetting it again.");
                beginJob(m);
            }
        }
    }

    public void stop() {
        for (BukkitTask t : new BukkitTask[]{secondTask, saveTask}) {
            if (t != null) {
                t.cancel();
            }
        }
        secondTask = null;
        saveTask = null;
    }

    public void shutdown() {
        stop();
        for (ResetJob j : jobs.values()) {
            if (j.task != null) {
                j.task.cancel();
            }
        }
        jobs.clear();
        saveAll();
    }

    public synchronized void saveAll() {
        if (nexus.database().isClosed()) {
            return;
        }
        for (Mine m : mines.values()) {
            try {
                store.saveState(m);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not save mine " + m.id, e);
            }
        }
    }

    // ---- areas

    public Mine mineAt(Block b) {
        return mineAt(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    public Mine mineAt(String world, int x, int y, int z) {
        for (Mine m : mines.values()) {
            if (m.contains(world, x, y, z)) {
                return m;
            }
        }
        return null;
    }

    public Location[] selection(UUID player) {
        return selections.computeIfAbsent(player, k -> new Location[2]);
    }

    public enum CreateResult { OK, EXISTS, BAD_ID, NO_TABLE, NO_SELECTION, OTHER_WORLD, OVERLAP, ERROR }

    public CreateResult create(Player creator, String id, String tableId, int resetMinutes, int resetPercent) {
        if (!id.matches("[a-z0-9_]{1,32}")) {
            return CreateResult.BAD_ID;
        }
        if (mines.containsKey(id)) {
            return CreateResult.EXISTS;
        }
        if (tables.get(tableId) == null) {
            return CreateResult.NO_TABLE;
        }
        Location[] sel = selection(creator.getUniqueId());
        if (sel[0] == null || sel[1] == null) {
            return CreateResult.NO_SELECTION;
        }
        if (!sel[0].getWorld().equals(sel[1].getWorld())) {
            return CreateResult.OTHER_WORLD;
        }
        Mine m = new Mine(id, sel[0].getWorld().getName(), sel[0].getBlockX(), sel[0].getBlockY(), sel[0].getBlockZ(), sel[1].getBlockX(), sel[1].getBlockY(), sel[1].getBlockZ(), tableId,
                resetMinutes, resetPercent);
        for (Mine other : mines.values()) {
            if (other.world.equals(m.world) && m.minX <= other.maxX && m.maxX >= other.minX && m.minY <= other.maxY && m.maxY >= other.minY && m.minZ <= other.maxZ && m.maxZ >= other.minZ) {
                return CreateResult.OVERLAP;
            }
        }
        m.lastReset = System.currentTimeMillis();
        try {
            store.insert(m);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not store a mine", e);
            return CreateResult.ERROR;
        }
        mines.put(id, m);
        defineRegion(m, creator.getName());
        beginJob(m);
        return CreateResult.OK;
    }

    private void defineRegion(Mine m, String by) {
        if (!settings.defineRegions() || !nexus.regions().available()) {
            return;
        }
        nexus.regions().define(new RegionSpec("mine_" + m.id, m.world, m.minX, m.minY, m.minZ, m.maxX, m.maxY, m.maxZ, 50,
                Map.of("break", true, "build", false), null, null, by));
    }

    public boolean delete(String id) {
        Mine m = mines.remove(id);
        if (m == null) {
            return false;
        }
        ResetJob j = jobs.remove(id);
        if (j != null && j.task != null) {
            j.task.cancel();
        }
        try {
            store.delete(id);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not delete mine " + id, e);
        }
        if (nexus.regions().available()) {
            nexus.regions().remove(m.world, "mine_" + m.id);
        }
        return true;
    }

    // ---- tiers

    public int tierOf(Player p) {
        int tier = PICKAXE_TIER.getOrDefault(p.getInventory().getItemInMainHand().getType(), -1);
        tier = Math.max(tier, 0);
        for (int i = 6; i >= 1; i--) {
            if (p.hasPermission("nexusmines.tier." + i)) {
                tier = Math.max(tier, i);
                break;
            }
        }
        return tier;
    }

    public int required(Mine m, Material block) {
        MineTable t = tables.get(m.table);
        return t == null ? 0 : t.tierOf(block);
    }

    // ---- resets

    public boolean reset(String id) {
        Mine m = mines.get(id);
        if (m == null || m.resetting) {
            return false;
        }
        beginJob(m);
        return true;
    }

    private void second() {
        long now = System.currentTimeMillis();
        for (Mine m : mines.values()) {
            if (m.resetting) {
                ejectPlayers(m);
                continue;
            }
            boolean timeUp = m.resetMinutes > 0 && now - m.lastReset >= m.resetMinutes * 60_000L;
            boolean full = m.resetPercent > 0 && m.minedFraction() * 100.0 >= m.resetPercent;
            if (timeUp || full) {
                int warn = settings.warnSeconds();
                if (warn > 0) {
                    if (warning.add(m.id)) {
                        warnInside(m, warn);
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            warning.remove(m.id);
                            if (mines.get(m.id) == m && !m.resetting) {
                                beginJob(m);
                            }
                        }, warn * 20L);
                    }
                } else if (warn <= 0) {
                    beginJob(m);
                }
            }
        }
    }

    private void warnInside(Mine m, int seconds) {
        for (Player p : playersIn(m)) {
            messages.send(p, "reset.warning", Placeholders.of("seconds", seconds));
        }
    }

    public List<Player> playersIn(Mine m) {
        List<Player> out = new ArrayList<>();
        World w = Bukkit.getWorld(m.world);
        if (w == null) {
            return out;
        }
        for (Player p : w.getPlayers()) {
            if (m.contains(p.getLocation())) {
                out.add(p);
            }
        }
        return out;
    }

    /** Moves everybody in the mine to its exit (or above it), so nobody is inside while blocks change. */
    public int ejectPlayers(Mine m) {
        int n = 0;
        for (Player p : playersIn(m)) {
            Location to = m.exit();
            if (to == null) {
                Location c = m.center();
                if (c == null) {
                    continue;
                }
                c.setY(c.getWorld().getHighestBlockYAt(c) + 1);
                to = c;
            }
            p.teleport(to);
            messages.send(p, "reset.ejected", Placeholders.of("mine", m.id));
            n++;
        }
        ejected += n;
        return n;
    }

    private void beginJob(Mine m) {
        MineTable t = tables.get(m.table);
        World w = Bukkit.getWorld(m.world);
        if (t == null || w == null) {
            plugin.getLogger().warning("Cannot reset mine " + m.id + ": missing table " + m.table + " or world " + m.world);
            return;
        }
        m.resetting = true;
        try {
            store.saveState(m);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not mark mine " + m.id + " as resetting", e);
        }
        ejectPlayers(m);
        ResetJob job = new ResetJob(m, t);
        jobs.put(m.id, job);
        job.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (job.step(w, settings.blocksPerTick())) {
                job.task.cancel();
                jobs.remove(m.id);
                m.mined = 0;
                m.lastReset = System.currentTimeMillis();
                m.resetting = false;
                resets++;
                try {
                    store.saveState(m);
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "Could not save mine " + m.id + " after reset", e);
                }
            }
        }, 1L, 1L);
    }

    public boolean isResetting(String id) {
        return jobs.containsKey(id);
    }

    public void counted(Mine m) {
        m.mined++;
    }

    public String eta(Mine m) {
        if (m.resetting) {
            return "resetting";
        }
        if (m.resetMinutes <= 0) {
            return "by mining only";
        }
        long left = Math.max(0, m.lastReset + m.resetMinutes * 60_000L - System.currentTimeMillis()) / 1000;
        return left >= 60 ? (left / 60) + " min" : left + " s";
    }

    public static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
