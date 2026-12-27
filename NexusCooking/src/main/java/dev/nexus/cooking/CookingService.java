package dev.nexus.cooking;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Stations, recipes, dishes, feasts and food buffs. */
public final class CookingService {

    public enum Add { ADDED, NOT_INGREDIENT, FULL, BUSY, STARTED, NO_TOOL }

    public record ActiveBuff(String dish, long until) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final CookingStore store;
    private final MessageBundle messages;
    private final Random random;
    private final NamespacedKey stationKey;
    private final NamespacedKey dishKey;
    private final NamespacedKey qualityKey;
    private final NamespacedKey bookKey;
    private final NamespacedKey farmProduce = new NamespacedKey("nexusfarming", "produce");
    private final NamespacedKey farmQuality = new NamespacedKey("nexusfarming", "quality");
    private final NamespacedKey fishId = new NamespacedKey("nexusfishing", "fish");

    private volatile Map<String, Defs.Dish> dishes;
    private volatile Map<String, Defs.Recipe> recipes;
    private volatile Map<String, Defs.Cookbook> books;
    private volatile List<Defs.Quality> qualities;
    private volatile CookingSettings settings;
    private volatile Set<String> usable = Set.of();
    private final Map<String, Station> stations = new ConcurrentHashMap<>();
    private final Map<UUID, List<ActiveBuff>> buffs = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastBuff = new ConcurrentHashMap<>();
    private BukkitTask ticker;
    private long cooked;
    private long eaten;
    private long served;

    public CookingService(Plugin plugin, NexusAPI nexus, CookingStore store, MessageBundle messages, Map<String, Defs.Dish> dishes, Map<String, Defs.Recipe> recipes,
                          Map<String, Defs.Cookbook> books, List<Defs.Quality> qualities, CookingSettings settings, Random random) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.random = random;
        this.stationKey = new NamespacedKey(plugin, "station");
        this.dishKey = new NamespacedKey(plugin, "dish");
        this.qualityKey = new NamespacedKey(plugin, "quality");
        this.bookKey = new NamespacedKey(plugin, "cookbook");
        update(dishes, recipes, books, qualities, settings);
    }

    public void update(Map<String, Defs.Dish> dishes, Map<String, Defs.Recipe> recipes, Map<String, Defs.Cookbook> books, List<Defs.Quality> qualities, CookingSettings settings) {
        this.dishes = dishes;
        this.recipes = recipes;
        this.books = books;
        this.qualities = qualities;
        this.settings = settings;
        Set<String> refs = new HashSet<>();
        for (Defs.Recipe r : recipes.values()) {
            refs.addAll(r.ingredients().keySet());
        }
        this.usable = refs;
    }

    public Map<String, Defs.Dish> dishes() {
        return dishes;
    }

    public Map<String, Defs.Recipe> recipes() {
        return recipes;
    }

    public Map<String, Defs.Cookbook> books() {
        return books;
    }

    public List<Defs.Quality> qualities() {
        return qualities;
    }

    public CookingSettings settings() {
        return settings;
    }

    public CookingStore store() {
        return store;
    }

    public int stationCount() {
        return stations.size();
    }

    public long cooked() {
        return cooked;
    }

    public long eaten() {
        return eaten;
    }

    public long served() {
        return served;
    }

    // ---- lifecycle

    public void load() throws SQLException {
        for (Station s : store.loadStations()) {
            stations.put(s.key(), s);
        }
    }

    public void start() {
        stop();
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    public void shutdown() {
        stop();
    }

    public void tick() {
        tickAt(System.currentTimeMillis());
    }

    void tickAt(long now) {
        for (Station s : stations.values()) {
            if (s.state == Station.State.COOKING && now >= s.readyAt) {
                s.state = Station.State.READY;
                persist(s);
            } else if (s.state == Station.State.READY && s.outputs <= 0) {
                reset(s);
                persist(s);
            }
        }
        for (var e : buffs.entrySet()) {
            e.getValue().removeIf(b -> b.until() <= now);
        }
        // drop players with nothing left to remember; running buffs and cooldowns survive a relog
        buffs.values().removeIf(List::isEmpty);
        lastBuff.values().removeIf(at -> now - at >= settings.buffCooldownSeconds() * 1000L);
    }

    private void reset(Station s) {
        s.state = Station.State.IDLE;
        s.recipe = "";
        s.outputs = 0;
        s.feast = false;
        s.contents.clear();
    }

    private void persist(Station s) {
        try {
            store.save(s);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save a station", e);
        }
    }

    // ---- items

    public String refOf(ItemStack s) {
        if (s == null || s.getType().isAir()) {
            return null;
        }
        if (s.hasItemMeta()) {
            var pdc = s.getItemMeta().getPersistentDataContainer();
            String crop = pdc.get(farmProduce, PersistentDataType.STRING);
            if (crop != null) {
                return "farming:" + crop;
            }
            String fish = pdc.get(fishId, PersistentDataType.STRING);
            if (fish != null) {
                return "fishing:" + fish;
            }
        }
        return "material:" + s.getType().name();
    }

    public int rankOfIngredient(ItemStack s) {
        if (s == null || !s.hasItemMeta()) {
            return 0;
        }
        String farm = s.getItemMeta().getPersistentDataContainer().get(farmQuality, PersistentDataType.STRING);
        if (farm == null) {
            return 0;
        }
        return switch (farm) {
            case "good" -> 1;
            case "excellent" -> 2;
            case "perfect" -> 3;
            default -> 0;
        };
    }

    public ItemStack stationItem(Station.Kind kind, int amount) {
        ItemStack s = new ItemStack(settings.blocks().get(kind), amount);
        ItemMeta m = s.getItemMeta();
        String name = switch (kind) {
            case POT -> "Cooking pot";
            case GRILL -> "Grill";
            case BOARD -> "Cutting board";
        };
        m.displayName(messages.format("<!italic><#4F8CFF>" + name, Placeholders.create(), null));
        m.lore(List.of(messages.format("<gray>Place it, then add ingredients.", Placeholders.create(), null)));
        m.getPersistentDataContainer().set(stationKey, PersistentDataType.STRING, kind.name());
        s.setItemMeta(m);
        return s;
    }

    public Station.Kind stationKindOf(ItemStack s) {
        if (s == null || !s.hasItemMeta()) {
            return null;
        }
        String v = s.getItemMeta().getPersistentDataContainer().get(stationKey, PersistentDataType.STRING);
        return v == null ? null : Station.Kind.valueOf(v);
    }

    public Defs.Quality qualityAt(int rank) {
        return qualities.get(Math.max(0, Math.min(qualities.size() - 1, rank)));
    }

    public ItemStack dishItem(Defs.Dish d, int rank, int amount) {
        ItemStack s = new ItemStack(d.item(), Math.max(1, amount));
        ItemMeta m = s.getItemMeta();
        Defs.Quality q = qualityAt(rank);
        m.displayName(messages.format("<!italic><white>" + d.name() + " <dark_gray>(<#9d8cff>" + q.name() + "<dark_gray>)", Placeholders.create(), null));
        List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
        for (Defs.Buff b : d.buffs()) {
            lore.add(messages.format("<gray>" + b.type().getKey().getKey().replace('_', ' ') + " " + (b.amplifier() + 1) + " <dark_gray>- <white>" + Math.round(b.seconds() * q.buff()) + "s", Placeholders.create(), null));
        }
        m.lore(lore);
        m.getPersistentDataContainer().set(dishKey, PersistentDataType.STRING, d.id());
        m.getPersistentDataContainer().set(qualityKey, PersistentDataType.INTEGER, rank);
        s.setItemMeta(m);
        return s;
    }

    public ItemStack cookbook(Defs.Cookbook b, int amount) {
        ItemStack s = new ItemStack(Material.WRITTEN_BOOK, amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(messages.format("<!italic><#FFB84D>" + b.name(), Placeholders.create(), null));
        m.lore(List.of(messages.format("<gray>Right click to learn its recipes.", Placeholders.create(), null)));
        m.getPersistentDataContainer().set(bookKey, PersistentDataType.STRING, b.id());
        s.setItemMeta(m);
        return s;
    }

    public String dishOf(ItemStack s) {
        return s == null || !s.hasItemMeta() ? null : s.getItemMeta().getPersistentDataContainer().get(dishKey, PersistentDataType.STRING);
    }

    public int qualityOf(ItemStack s) {
        return s == null || !s.hasItemMeta() ? 0 : s.getItemMeta().getPersistentDataContainer().getOrDefault(qualityKey, PersistentDataType.INTEGER, 0);
    }

    public String bookOf(ItemStack s) {
        return s == null || !s.hasItemMeta() ? null : s.getItemMeta().getPersistentDataContainer().get(bookKey, PersistentDataType.STRING);
    }

    // ---- cookbooks

    /** Learns the recipes of a book. The book is only used up when it taught something new. Returns how many were new, or -1 for an unknown book. */
    public int readBook(Player p, ItemStack book) {
        Defs.Cookbook b = books.get(bookOf(book));
        if (b == null) {
            return -1;
        }
        int fresh = 0;
        try {
            for (String r : b.recipes()) {
                if (recipes.containsKey(r) && store.discover(p.getUniqueId(), r)) {
                    fresh++;
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not record recipes from a cookbook", e);
            return -1;
        }
        if (fresh > 0) {
            book.setAmount(book.getAmount() - 1);
        }
        return fresh;
    }

    // ---- stations

    public Station stationAt(Block b) {
        return stations.get(Station.key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
    }

    public int stationsOf(UUID owner) {
        int n = 0;
        for (Station s : stations.values()) {
            if (s.owner.equals(owner)) {
                n++;
            }
        }
        return n;
    }

    public Station place(UUID owner, Block b, Station.Kind kind) {
        try {
            // A row can outlive its block (world restored, blocks removed by another tool). The new block replaces it.
            Station stale = stations.remove(Station.key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
            if (stale != null) {
                store.delete(stale.id);
            }
            long id = store.insert(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), kind, owner);
            Station s = new Station(id, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), kind, owner);
            stations.put(s.key(), s);
            return s;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not store a station", e);
            return null;
        }
    }

    /** Deletes the station row first, then returns what it held (null when the database refused). */
    public List<ItemStack> remove(Station s) {
        try {
            if (!store.delete(s.id)) {
                stations.remove(s.key());
                return List.of();
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not delete a station", e);
            return null;
        }
        stations.remove(s.key());
        List<ItemStack> out = new ArrayList<>();
        if (s.state == Station.State.IDLE) {
            for (String c : s.contents) {
                out.add(ItemSerializer.fromBase64(c));
            }
        }
        return out;
    }

    public boolean isIngredient(ItemStack s) {
        String ref = refOf(s);
        return ref != null && usable.contains(ref);
    }

    public Defs.Recipe match(Station.Kind kind, List<String> refs) {
        Map<String, Integer> have = new HashMap<>();
        for (String r : refs) {
            have.merge(r, 1, Integer::sum);
        }
        for (Defs.Recipe r : recipes.values()) {
            if (r.station() == kind && r.ingredients().equals(have)) {
                return r;
            }
        }
        return null;
    }

    public Add add(Player p, Station s, ItemStack hand) {
        if (s.state != Station.State.IDLE) {
            return Add.BUSY;
        }
        if (!isIngredient(hand)) {
            return Add.NOT_INGREDIENT;
        }
        if (s.contents.size() >= settings.maxContents()) {
            return Add.FULL;
        }
        ItemStack one = hand.clone();
        one.setAmount(1);
        s.contents.add(ItemSerializer.toBase64(one));
        List<String> refs = new ArrayList<>();
        int rankSum = 0;
        for (String c : s.contents) {
            ItemStack it = ItemSerializer.fromBase64(c);
            refs.add(refOf(it));
            rankSum += rankOfIngredient(it);
        }
        Defs.Recipe r = match(s.kind, refs);
        if (r != null && r.tool() != null) {
            ItemStack off = p.getInventory().getItemInOffHand();
            if (off.getType() != r.tool()) {
                s.contents.remove(s.contents.size() - 1);
                return Add.NO_TOOL;
            }
        }
        try {
            store.save(s);
        } catch (SQLException e) {
            s.contents.remove(s.contents.size() - 1);
            plugin.getLogger().log(Level.WARNING, "Could not save a station", e);
            return Add.BUSY;
        }
        hand.setAmount(hand.getAmount() - 1);
        if (r == null) {
            return Add.ADDED;
        }
        if (r.tool() != null) {
            wear(p.getInventory().getItemInOffHand(), p);
        }
        int rank = (int) Math.round(rankSum / (double) Math.max(1, refs.size()) + random.nextGaussian() * settings.qualityNoise());
        s.quality = Math.max(0, Math.min(qualities.size() - 1, rank));
        s.recipe = r.id();
        s.outputs = r.yield();
        s.feast = r.feast();
        s.readyAt = System.currentTimeMillis() + r.seconds() * 1000L;
        s.state = Station.State.COOKING;
        persist(s);
        try {
            if (store.discover(p.getUniqueId(), r.id())) {
                messages.send(p, "recipe.discovered", Placeholders.of("name", r.name()));
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not record a discovery", e);
        }
        return Add.STARTED;
    }

    private void wear(ItemStack tool, Player p) {
        if (tool.getItemMeta() instanceof Damageable d && tool.getType().getMaxDurability() > 0) {
            d.setDamage(d.getDamage() + 1);
            tool.setItemMeta(d);
            if (d.getDamage() >= tool.getType().getMaxDurability()) {
                p.getInventory().setItemInOffHand(null);
            }
        }
    }

    public List<ItemStack> emptyStation(Station s) {
        if (s.state != Station.State.IDLE || s.contents.isEmpty()) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        for (String c : s.contents) {
            out.add(ItemSerializer.fromBase64(c));
        }
        s.contents.clear();
        try {
            store.save(s);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not empty a station", e);
            out.forEach(i -> s.contents.add(ItemSerializer.toBase64(i)));
            return List.of();
        }
        return out;
    }

    /**
     * Collects a finished dish. A normal recipe hands over every portion at once; a feast hands over one portion per click.
     * The row is decremented first, so two players clicking together split the portions and never get the same one twice.
     */
    public ItemStack collect(Player p, Station s) {
        if (s.state != Station.State.READY) {
            return null;
        }
        Defs.Recipe r = recipes.get(s.recipe);
        Defs.Dish d = r == null ? null : dishes.get(r.dish());
        if (d == null) {
            return null;
        }
        boolean feast = s.feast;
        int take = feast ? 1 : s.outputs;
        try {
            if (take <= 0 || !store.takeOutputs(s.id, take)) {
                return null;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not take a portion", e);
            return null;
        }
        s.outputs -= take;
        if (s.outputs <= 0) {
            reset(s);
            persist(s);
        }
        cooked += take;
        if (feast) {
            served++;
        }
        store.count(p.getUniqueId(), true, take);
        CustomProgress.fire(p, "nexuscooking:dish", take, p.getLocation());
        return dishItem(d, s.quality, take);
    }

    // ---- eating

    /** How many players still have buffs or a buff cooldown held in memory. */
    int buffEntries() {
        return Math.max(buffs.size(), lastBuff.size());
    }

    public List<ActiveBuff> activeBuffs(UUID id) {
        List<ActiveBuff> list = buffs.get(id);
        long now = System.currentTimeMillis();
        if (list == null) {
            return List.of();
        }
        list.removeIf(b -> b.until() <= now);
        return List.copyOf(list);
    }

    public enum Eat { BUFFED, NO_BUFF, CAPPED, COOLDOWN, NOT_A_DISH }

    /** Applies the buffs of a dish when the caps allow it. The food itself is always eaten by vanilla. */
    public Eat eat(Player p, ItemStack dish) {
        Defs.Dish d = dishes.get(dishOf(dish));
        if (d == null) {
            return Eat.NOT_A_DISH;
        }
        eaten++;
        store.count(p.getUniqueId(), false, 1);
        if (d.buffs().isEmpty()) {
            return Eat.NO_BUFF;
        }
        long now = System.currentTimeMillis();
        List<ActiveBuff> list = buffs.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>());
        list.removeIf(b -> b.until() <= now);
        boolean sameDish = list.stream().anyMatch(b -> b.dish().equals(d.id()));
        long last = lastBuff.getOrDefault(p.getUniqueId(), 0L);
        if (now - last < settings.buffCooldownSeconds() * 1000L) {
            return Eat.COOLDOWN;
        }
        if (!sameDish && list.size() >= settings.buffCap()) {
            return Eat.CAPPED;
        }
        Defs.Quality q = qualityAt(qualityOf(dish));
        long longest = 0;
        for (Defs.Buff b : d.buffs()) {
            int ticks = (int) Math.round(b.seconds() * q.buff() * 20);
            p.addPotionEffect(new PotionEffect(b.type(), ticks, b.amplifier(), false, true, true), false);
            longest = Math.max(longest, ticks * 50L);
        }
        list.removeIf(b -> b.dish().equals(d.id()));
        list.add(new ActiveBuff(d.id(), now + longest));
        lastBuff.put(p.getUniqueId(), now);
        CustomProgress.fire(p, "nexuscooking:eat", 1, p.getLocation());
        return Eat.BUFFED;
    }
}
