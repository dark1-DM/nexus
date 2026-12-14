package dev.nexus.farming;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.type.Farmland;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Crops, fertilisers, sprinklers and scarecrows. Growth is a number on each plot, not a block tick. */
public final class FarmService {

    public record Status(CropDef crop, double fraction, boolean ready, int quality, double speed) {
    }

    public record DeviceInst(String world, int x, int y, int z, Device type, UUID owner) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final FarmStore store;
    private final MessageBundle messages;
    private final Random random = new Random();
    private final NamespacedKey seedKey;
    private final NamespacedKey fertKey;
    private final NamespacedKey deviceKey;
    private final NamespacedKey produceKey;
    private final NamespacedKey qualityKey;

    private volatile Map<String, CropDef> crops;
    private volatile Map<String, Fertiliser> fertilisers;
    private volatile Map<String, Device> devices;
    private volatile FarmSettings settings;
    private volatile FarmHooks hooks = FarmHooks.none();

    private final Map<String, Plot> plots = new ConcurrentHashMap<>();
    private final Map<Long, Set<String>> byChunk = new HashMap<>();
    private final Map<String, DeviceInst> deviceAt = new ConcurrentHashMap<>();
    private final ArrayDeque<Plot> queue = new ArrayDeque<>();
    private BukkitTask sweepTask;
    private BukkitTask batchTask;
    private BukkitTask saveTask;
    private long harvests;
    private long planted;
    private long lastSweepMillis;
    private int lastSweepPlots;

    public FarmService(Plugin plugin, NexusAPI nexus, FarmStore store, MessageBundle messages, Map<String, CropDef> crops, Map<String, Fertiliser> fertilisers,
                       Map<String, Device> devices, FarmSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.crops = crops;
        this.fertilisers = fertilisers;
        this.devices = devices;
        this.settings = settings;
        this.seedKey = new NamespacedKey(plugin, "seed");
        this.fertKey = new NamespacedKey(plugin, "fertiliser");
        this.deviceKey = new NamespacedKey(plugin, "device");
        this.produceKey = new NamespacedKey(plugin, "produce");
        this.qualityKey = new NamespacedKey(plugin, "quality");
    }

    // ---- loading and lifecycle

    public void hooks(FarmHooks hooks) {
        this.hooks = hooks;
    }

    public void update(Map<String, CropDef> crops, Map<String, Fertiliser> fertilisers, Map<String, Device> devices, FarmSettings settings) {
        this.crops = crops;
        this.fertilisers = fertilisers;
        this.devices = devices;
        this.settings = settings;
    }

    public void load() throws SQLException {
        for (Plot p : store.loadPlots()) {
            track(p);
        }
        for (FarmStore.DeviceRow d : store.loadDevices()) {
            Device type = devices.get(d.type());
            if (type != null) {
                deviceAt.put(Plot.key(d.world(), d.x(), d.y(), d.z()), new DeviceInst(d.world(), d.x(), d.y(), d.z(), type, d.owner()));
            }
        }
    }

    public void start() {
        stop();
        long every = settings.sweepSeconds() * 20L;
        sweepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::beginSweep, every, every);
        saveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::save, settings.saveSeconds() * 20L, settings.saveSeconds() * 20L);
    }

    public void stop() {
        for (BukkitTask t : new BukkitTask[]{sweepTask, batchTask, saveTask}) {
            if (t != null) {
                t.cancel();
            }
        }
        sweepTask = null;
        batchTask = null;
        saveTask = null;
    }

    public void shutdown() {
        stop();
        save();
    }

    public synchronized void save() {
        if (nexus.database().isClosed()) {
            return;
        }
        List<Plot> dirty = new ArrayList<>();
        for (Plot p : plots.values()) {
            if (p.dirty) {
                p.dirty = false;
                dirty.add(p);
            }
        }
        try {
            store.saveAll(dirty);
        } catch (SQLException e) {
            for (Plot p : dirty) {
                p.dirty = true;
            }
            plugin.getLogger().log(Level.WARNING, "Could not save crop growth, will retry", e);
        }
    }

    // ---- lookups

    public Map<String, CropDef> crops() {
        return crops;
    }

    public CropDef crop(String id) {
        return crops.get(id);
    }

    public Map<String, Fertiliser> fertilisers() {
        return fertilisers;
    }

    public Map<String, Device> devices() {
        return devices;
    }

    public FarmSettings settings() {
        return settings;
    }

    public FarmHooks seasons() {
        return hooks;
    }

    public FarmStore store() {
        return store;
    }

    public int plotCount() {
        return plots.size();
    }

    public int deviceCount() {
        return deviceAt.size();
    }

    public long harvests() {
        return harvests;
    }

    public long planted() {
        return planted;
    }

    public long lastSweepMillis() {
        return lastSweepMillis;
    }

    public int lastSweepPlots() {
        return lastSweepPlots;
    }

    public Plot plotAt(Block b) {
        return plots.get(Plot.key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
    }

    public DeviceInst deviceAt(Block b) {
        return deviceAt.get(Plot.key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
    }

    /** Public view of a crop at a location, for other plugins. */
    public Optional<Status> cropAt(Location loc) {
        Plot p = plotAt(loc.getBlock());
        CropDef def = p == null ? null : crops.get(p.crop);
        if (def == null) {
            return Optional.empty();
        }
        double f = Math.min(1.0, p.progress / (def.growthMinutes() * 60_000.0));
        return Optional.of(new Status(def, f, f >= 1.0, Math.min(100, settings.qualityBase() + Math.min(settings.qualityCap(), p.fertQuality)), 1.0 + Math.min(settings.speedCap(), p.fertSpeed)));
    }

    // ---- items

    public ItemStack seed(CropDef d, int amount) {
        ItemStack s = new ItemStack(d.seed(), amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(messages.format("<!italic><#5CE1A0>" + d.name() + " seeds", Placeholders.create(), null));
        m.lore(List.of(plain("<gray>Plant on tilled soil."), plain("<gray>Ready after <white>" + minutes(d.growthMinutes()))));
        m.getPersistentDataContainer().set(seedKey, PersistentDataType.STRING, d.id());
        s.setItemMeta(m);
        return s;
    }

    public ItemStack fertiliser(Fertiliser f, int amount) {
        ItemStack s = new ItemStack(f.item(), amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(plain("<!italic><#FFB84D>" + f.name()));
        List<Component> lore = new ArrayList<>();
        lore.add(plain("<gray>Right click a growing crop."));
        if (f.speed() > 0) {
            lore.add(plain("<gray>Growth <white>+" + Math.round(f.speed() * 100) + "%"));
        }
        if (f.quality() > 0) {
            lore.add(plain("<gray>Quality <white>+" + f.quality()));
        }
        if (f.yield() > 0) {
            lore.add(plain("<gray>Yield <white>+" + Math.round(f.yield() * 100) + "%"));
        }
        m.lore(lore);
        m.getPersistentDataContainer().set(fertKey, PersistentDataType.STRING, f.id());
        s.setItemMeta(m);
        return s;
    }

    public ItemStack device(Device d, int amount) {
        ItemStack s = new ItemStack(d.block(), amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(plain("<!italic><#4F8CFF>" + d.name()));
        m.lore(List.of(plain(d.kind() == Device.Kind.SPRINKLER ? "<gray>Waters and speeds up crops within <white>" + d.radius() + "<gray> blocks."
                : "<gray>Raises harvest quality within <white>" + d.radius() + "<gray> blocks.")));
        m.getPersistentDataContainer().set(deviceKey, PersistentDataType.STRING, d.id());
        s.setItemMeta(m);
        return s;
    }

    public ItemStack produce(CropDef d, Tier tier, int amount) {
        ItemStack s = new ItemStack(d.produce(), Math.max(1, Math.min(amount, d.produce().getMaxStackSize())));
        ItemMeta m = s.getItemMeta();
        m.displayName(plain("<!italic><white>" + d.name() + " <dark_gray>(<#9d8cff>" + tier.name() + "<dark_gray>)"));
        m.lore(List.of(plain("<gray>Quality: <#9d8cff>" + tier.name())));
        var pdc = m.getPersistentDataContainer();
        pdc.set(produceKey, PersistentDataType.STRING, d.id());
        pdc.set(qualityKey, PersistentDataType.STRING, tier.id());
        s.setItemMeta(m);
        return s;
    }

    public String seedOf(ItemStack s) {
        return tag(s, seedKey);
    }

    public String fertiliserOf(ItemStack s) {
        return tag(s, fertKey);
    }

    public String deviceOf(ItemStack s) {
        return tag(s, deviceKey);
    }

    public String produceOf(ItemStack s) {
        return tag(s, produceKey);
    }

    /** Quality tier id of a harvested item, or null. */
    public String qualityOf(ItemStack s) {
        return tag(s, qualityKey);
    }

    private static String tag(ItemStack s, NamespacedKey key) {
        if (s == null || !s.hasItemMeta()) {
            return null;
        }
        return s.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    private Component plain(String text) {
        return messages.format(text, Placeholders.create(), null);
    }

    private static String minutes(double m) {
        if (m < 1) {
            return Math.round(m * 60) + " s";
        }
        return m == Math.floor(m) ? (long) m + " min" : String.format(java.util.Locale.ROOT, "%.1f min", m);
    }

    // ---- planting

    private void track(Plot p) {
        plots.put(p.key(), p);
        synchronized (byChunk) {
            byChunk.computeIfAbsent(Plot.chunkKey(p.x, p.z), k -> new HashSet<>()).add(p.key());
        }
    }

    private void untrack(Plot p) {
        plots.remove(p.key());
        synchronized (byChunk) {
            Set<String> set = byChunk.get(Plot.chunkKey(p.x, p.z));
            if (set != null) {
                set.remove(p.key());
                if (set.isEmpty()) {
                    byChunk.remove(Plot.chunkKey(p.x, p.z));
                }
            }
        }
    }

    public enum PlantResult { OK, DISABLED, WRONG_BLOCK, TAKEN, ERROR }

    /** Registers the crop block a player just placed (or one a replant put down). */
    public PlantResult plant(UUID owner, Block block, CropDef def) {
        if (block.getType() != def.block()) {
            return PlantResult.WRONG_BLOCK;
        }
        if (plotAt(block) != null) {
            return PlantResult.TAKEN;
        }
        try {
            long now = System.currentTimeMillis();
            long id = store.insert(block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), def.id(), owner, now);
            if (id == 0) {
                return PlantResult.TAKEN;
            }
            track(new Plot(id, block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), def.id(), owner, now, 0, now, 0, 0, 0));
            planted++;
            setAge(block, 0, def);
            return PlantResult.OK;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not store a planted crop", e);
            return PlantResult.ERROR;
        }
    }

    public boolean addDevice(UUID owner, Block block, Device type) {
        String key = Plot.key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (deviceAt.containsKey(key)) {
            return false;
        }
        try {
            store.addDevice(block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), type.id(), owner);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not store a farm device", e);
            return false;
        }
        deviceAt.put(key, new DeviceInst(block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), type, owner));
        return true;
    }

    public void removeDevice(Block block) {
        DeviceInst d = deviceAt.remove(Plot.key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
        if (d != null) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    store.removeDevice(d.world(), d.x(), d.y(), d.z());
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "Could not remove a farm device row", e);
                }
            });
        }
    }

    public int devicesOf(UUID owner) {
        int n = 0;
        for (DeviceInst d : deviceAt.values()) {
            if (d.owner().equals(owner)) {
                n++;
            }
        }
        return n;
    }

    /** Forgets a crop whose block is gone. The row is deleted on a worker thread; nothing is paid out. */
    public void drop(Plot p) {
        untrack(p);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                store.delete(p.id);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not remove a crop row", e);
            }
        });
    }

    // ---- fertiliser

    /** Applies one fertiliser. False when the plot is already at the cap for everything the item gives. */
    public boolean fertilise(Plot p, Fertiliser f) {
        boolean changed = false;
        if (f.speed() > 0 && p.fertSpeed < settings.speedCap()) {
            p.fertSpeed = Math.min(settings.speedCap(), p.fertSpeed + f.speed());
            changed = true;
        }
        if (f.quality() > 0 && p.fertQuality < settings.qualityCap()) {
            p.fertQuality = Math.min(settings.qualityCap(), p.fertQuality + f.quality());
            changed = true;
        }
        if (f.yield() > 0 && p.fertYield < settings.yieldCap()) {
            p.fertYield = Math.min(settings.yieldCap(), p.fertYield + f.yield());
            changed = true;
        }
        if (changed) {
            p.dirty = true;
        }
        return changed;
    }

    // ---- growth

    public boolean greenhouse(Location loc) {
        List<String> prefixes = settings.greenhousePrefixes();
        if (prefixes.isEmpty() || !nexus.regions().available()) {
            return false;
        }
        for (var r : nexus.regions().regionsAt(loc)) {
            for (String pre : prefixes) {
                if (r.id().toLowerCase(java.util.Locale.ROOT).startsWith(pre.toLowerCase(java.util.Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean within(DeviceInst d, Block b) {
        return d.world().equals(b.getWorld().getName()) && Math.abs(d.x() - b.getX()) <= d.type().radius() && Math.abs(d.z() - b.getZ()) <= d.type().radius()
                && Math.abs(d.y() - b.getY()) <= 3;
    }

    public double deviceAmount(Block b, Device.Kind kind) {
        double sum = 0;
        for (DeviceInst d : deviceAt.values()) {
            if (d.type().kind() == kind && within(d, b)) {
                sum += d.type().amount();
            }
        }
        return sum;
    }

    /** Speed of growth right now relative to the listed minutes (1.0 is the listed time). */
    public double rate(Plot p, CropDef def, Block block) {
        String world = block.getWorld().getName();
        boolean greenhouse = greenhouse(block.getLocation());
        double m = hooks.modifier(world, "crop-growth");
        if (!greenhouse && !def.inSeason(hooks.season(world))) {
            m *= settings.outOfSeasonGrowth();
        }
        if (block.getLightLevel() < def.minLight()) {
            return 0;
        }
        double sprinkle = deviceAmount(block, Device.Kind.SPRINKLER);
        if (def.needsWater() && sprinkle <= 0) {
            Block below = block.getRelative(0, -1, 0);
            if (!(below.getBlockData() instanceof Farmland f) || f.getMoisture() == 0) {
                m *= settings.dryGrowth();
            }
        }
        return m * (1.0 + Math.min(settings.speedCap(), p.fertSpeed + sprinkle));
    }

    private void setAge(Block block, int age, CropDef def) {
        if (block.getBlockData() instanceof Ageable a) {
            a.setAge(Math.max(0, Math.min(a.getMaximumAge(), age)));
            block.setBlockData(a, false);
        }
    }

    /** Brings one plot up to {@code now}. Needs the chunk to be loaded. */
    public void advance(Plot p, long now) {
        CropDef def = crops.get(p.crop);
        World w = Bukkit.getWorld(p.world);
        if (def == null || w == null || !w.isChunkLoaded(p.x >> 4, p.z >> 4)) {
            return;
        }
        Block block = w.getBlockAt(p.x, p.y, p.z);
        if (block.getType() != def.block()) {
            drop(p);
            return;
        }
        long elapsed = Math.max(0, now - p.lastUpdate);
        p.lastUpdate = now;
        double total = def.growthMinutes() * 60_000.0;
        if (p.progress < total && elapsed > 0) {
            p.progress = Math.min(total, p.progress + elapsed * rate(p, def, block));
        }
        p.dirty = true;
        if (block.getBlockData() instanceof Ageable a) {
            int max = a.getMaximumAge();
            int stage = p.progress >= total ? max : (int) Math.min(max - 1, Math.floor(p.progress / total * (max + 1)));
            if (a.getAge() != stage) {
                a.setAge(stage);
                block.setBlockData(a, false);
            }
        }
    }

    /** Catch-up for a chunk that just loaded. */
    public void chunkLoaded(World w, int cx, int cz) {
        List<Plot> list = new ArrayList<>();
        synchronized (byChunk) {
            Set<String> keys = byChunk.get(((long) cx << 32) | (cz & 0xFFFFFFFFL));
            if (keys == null) {
                return;
            }
            for (String k : keys) {
                Plot p = plots.get(k);
                if (p != null && p.world.equals(w.getName())) {
                    list.add(p);
                }
            }
        }
        long now = System.currentTimeMillis();
        for (Plot p : list) {
            advance(p, now);
        }
    }

    private void beginSweep() {
        if (!queue.isEmpty()) {
            return;
        }
        for (Plot p : plots.values()) {
            World w = Bukkit.getWorld(p.world);
            if (w != null && w.isChunkLoaded(p.x >> 4, p.z >> 4)) {
                queue.add(p);
            }
        }
        lastSweepPlots = queue.size();
        lastSweepMillis = 0;
        if (queue.isEmpty()) {
            return;
        }
        batchTask = Bukkit.getScheduler().runTaskTimer(plugin, this::batch, 1L, 1L);
    }

    private void batch() {
        long started = System.nanoTime();
        long now = System.currentTimeMillis();
        int budgetNanos = 2_000_000;
        int count = 0;
        Plot p;
        while ((p = queue.poll()) != null) {
            if (plots.get(p.key()) == p) {
                advance(p, now);
            }
            count++;
            if (count % 16 == 0 && System.nanoTime() - started > budgetNanos) {
                break;
            }
        }
        lastSweepMillis += (System.nanoTime() - started) / 1_000_000;
        if (queue.isEmpty() && batchTask != null) {
            batchTask.cancel();
            batchTask = null;
        }
    }

    /** Runs the whole sweep at once (tests and /farming sweep). */
    public void sweepNow() {
        long now = System.currentTimeMillis();
        for (Plot p : new ArrayList<>(plots.values())) {
            advance(p, now);
        }
    }

    // ---- harvest

    public int qualityPoints(Plot p, Block block) {
        String world = block.getWorld().getName();
        CropDef def = crops.get(p.crop);
        int pts = settings.qualityBase() + random.nextInt(settings.qualitySpread()) + Math.min(settings.qualityCap(), p.fertQuality);
        pts += (int) Math.round(deviceAmount(block, Device.Kind.SCARECROW));
        if (def != null && def.inSeason(hooks.season(world))) {
            pts += 5;
        }
        return pts;
    }

    public boolean ready(Plot p) {
        CropDef def = crops.get(p.crop);
        return def != null && p.progress >= def.growthMinutes() * 60_000.0;
    }

    public int yieldFor(Plot p, CropDef def, Tier tier, String world) {
        double base = def.minYield() + random.nextInt(def.maxYield() - def.minYield() + 1);
        double v = base * tier.yield() * (1.0 + Math.min(settings.yieldCap(), p.fertYield)) * hooks.modifier(world, "crop-yield");
        int whole = (int) Math.floor(v);
        if (random.nextDouble() < v - whole) {
            whole++;
        }
        return Math.max(1, whole);
    }

    /**
     * Pays out a ripe crop exactly once: the database row is deleted first and the items are only made when that
     * delete removed a row. Returns the items, or an empty list when somebody else already took it.
     */
    public List<ItemStack> harvest(Player player, Block block, Plot p) {
        CropDef def = crops.get(p.crop);
        if (def == null || !ready(p)) {
            return List.of();
        }
        try {
            if (!store.delete(p.id)) {
                untrack(p);
                return List.of();
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Harvest refused, the crop row could not be deleted", e);
            return List.of();
        }
        untrack(p);
        int points = qualityPoints(p, block);
        Tier tier = settings.tierFor(points);
        int count = yieldFor(p, def, tier, block.getWorld().getName());
        List<ItemStack> out = new ArrayList<>();
        int left = count;
        int stack = def.produce().getMaxStackSize();
        while (left > 0) {
            int n = Math.min(stack, left);
            out.add(produce(def, tier, n));
            left -= n;
        }
        harvests++;
        if (player != null) {
            store.recordHarvest(player.getUniqueId(), def.id(), tier.id(), settings.rank(tier.id()), settings::rank);
            messages.send(player, "harvest", Placeholders.create().add("crop", def.name()).add("amount", count).add("quality", tier.name()));
        }
        return out;
    }

    /** Puts a seedling back after a harvest when replanting is on. */
    public void replant(UUID owner, Block block, CropDef def) {
        if (block.getType().isAir()) {
            Block below = block.getRelative(0, -1, 0);
            Material soil = def.block() == Material.NETHER_WART ? Material.SOUL_SAND : Material.FARMLAND;
            if (below.getType() == soil) {
                block.setType(def.block(), false);
                plant(owner, block, def);
            }
        }
    }

    public ItemStack seedBack(CropDef def) {
        return seed(def, 1);
    }

    public Collection<DeviceInst> deviceInstances() {
        return deviceAt.values();
    }

    public Collection<Plot> allPlots() {
        return plots.values();
    }

    public void announce(Player p, String key, Placeholders ph) {
        messages.send(p, key, ph);
    }
}
