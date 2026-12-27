package dev.nexus.alchemy;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.core.util.ItemSerializer;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Stations, recipes, flasks and drinking. */
public final class AlchemyService {

    public enum Drink { OK, NOT_A_FLASK, SICK, COMBAT, WORLD }

    public enum Add { ADDED, NOT_INGREDIENT, FULL, BUSY, STARTED }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final AlchemyStore store;
    private final MessageBundle messages;
    private final Random random;
    private final NamespacedKey ingredientKey;
    private final NamespacedKey stationKey;
    private final NamespacedKey potionKey;
    private final NamespacedKey qualityKey;
    private final NamespacedKey dosesKey;
    private final NamespacedKey rankKey;
    private final NamespacedKey farmProduce = new NamespacedKey("nexusfarming", "produce");
    private final NamespacedKey farmQuality = new NamespacedKey("nexusfarming", "quality");
    private final NamespacedKey fishId = new NamespacedKey("nexusfishing", "fish");

    private volatile Map<String, Defs.PotionDef> potions;
    private volatile Map<String, Defs.RecipeDef> recipes;
    private volatile Map<String, Defs.IngredientDef> ingredients;
    private volatile List<Defs.Quality> qualities;
    private volatile AlchemySettings settings;
    private volatile AlchemyHooks hooks = AlchemyHooks.none();
    private volatile Set<String> usable = Set.of();
    private final Map<String, Station> stations = new ConcurrentHashMap<>();
    private final Map<UUID, int[]> sickness = new ConcurrentHashMap<>();
    private final Map<UUID, Long> sicknessAt = new ConcurrentHashMap<>();
    private BukkitTask ticker;
    private long brewed;
    private long drunk;

    public AlchemyService(Plugin plugin, NexusAPI nexus, AlchemyStore store, MessageBundle messages, Map<String, Defs.PotionDef> potions, Map<String, Defs.RecipeDef> recipes,
                          Map<String, Defs.IngredientDef> ingredients, List<Defs.Quality> qualities, AlchemySettings settings, Random random) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.random = random;
        this.ingredientKey = new NamespacedKey(plugin, "ingredient");
        this.stationKey = new NamespacedKey(plugin, "station");
        this.potionKey = new NamespacedKey(plugin, "potion");
        this.qualityKey = new NamespacedKey(plugin, "quality");
        this.dosesKey = new NamespacedKey(plugin, "doses");
        this.rankKey = new NamespacedKey(plugin, "rank");
        update(potions, recipes, ingredients, qualities, settings);
    }

    public void update(Map<String, Defs.PotionDef> potions, Map<String, Defs.RecipeDef> recipes, Map<String, Defs.IngredientDef> ingredients, List<Defs.Quality> qualities, AlchemySettings settings) {
        this.potions = potions;
        this.recipes = recipes;
        this.ingredients = ingredients;
        this.qualities = qualities;
        this.settings = settings;
        Set<String> refs = new HashSet<>();
        for (Defs.RecipeDef r : recipes.values()) {
            refs.addAll(r.ingredients().keySet());
        }
        this.usable = refs;
    }

    public void hooks(AlchemyHooks hooks) {
        this.hooks = hooks;
    }

    public Map<String, Defs.PotionDef> potions() {
        return potions;
    }

    public Map<String, Defs.RecipeDef> recipes() {
        return recipes;
    }

    public Map<String, Defs.IngredientDef> ingredients() {
        return ingredients;
    }

    public List<Defs.Quality> qualities() {
        return qualities;
    }

    public AlchemySettings settings() {
        return settings;
    }

    public AlchemyStore store() {
        return store;
    }

    public int stationCount() {
        return stations.size();
    }

    public long brewed() {
        return brewed;
    }

    public long drunk() {
        return drunk;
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

    /** Moves brewing stations to READY and barrels to DONE when their time is up; also lets sickness wear off. */
    public void tick() {
        tickAt(System.currentTimeMillis());
    }

    void tickAt(long now) {
        for (Station s : stations.values()) {
            if (s.state == Station.State.BREWING && now >= s.readyAt) {
                s.state = Station.State.READY;
                persist(s);
            } else if (s.state == Station.State.READY && s.outputs <= 0) {
                s.state = Station.State.IDLE;
                s.recipe = "";
                s.contents.clear();
                persist(s);
            } else if (s.state == Station.State.AGING && now >= s.readyAt) {
                s.state = Station.State.DONE;
                persist(s);
            }
        }
        int decay = settings.sicknessDecaySeconds() * 1000;
        for (var e : sicknessAt.entrySet()) {
            int[] stack = sickness.get(e.getKey());
            if (stack != null && stack[0] > 0 && now - e.getValue() >= decay) {
                stack[0]--;
                sicknessAt.put(e.getKey(), now);
            }
        }
        // a player with no sickness left needs no entry; one who still has some keeps it through a relog
        sickness.values().removeIf(stack -> stack[0] <= 0);
        sicknessAt.keySet().retainAll(sickness.keySet());
    }

    /** How many players still have sickness stacks held in memory. */
    int sicknessEntries() {
        return Math.max(sickness.size(), sicknessAt.size());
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
        if (s == null || s.getType().isAir() || !s.hasItemMeta()) {
            return s == null || s.getType().isAir() ? null : "material:" + s.getType().name();
        }
        var pdc = s.getItemMeta().getPersistentDataContainer();
        String own = pdc.get(ingredientKey, PersistentDataType.STRING);
        if (own != null) {
            return "alchemy:" + own;
        }
        String crop = pdc.get(farmProduce, PersistentDataType.STRING);
        if (crop != null) {
            return "farming:" + crop;
        }
        String fish = pdc.get(fishId, PersistentDataType.STRING);
        if (fish != null) {
            return "fishing:" + fish;
        }
        return "material:" + s.getType().name();
    }

    /** Quality rank of an ingredient stack: its own tag, a Farming quality tier, or 0. */
    public int rankOfIngredient(ItemStack s) {
        if (s == null || !s.hasItemMeta()) {
            return 0;
        }
        var pdc = s.getItemMeta().getPersistentDataContainer();
        Integer own = pdc.get(rankKey, PersistentDataType.INTEGER);
        if (own != null) {
            return own;
        }
        String farm = pdc.get(farmQuality, PersistentDataType.STRING);
        if (farm != null) {
            return switch (farm) {
                case "good" -> 1;
                case "excellent" -> 2;
                case "perfect" -> 3;
                default -> 0;
            };
        }
        return 0;
    }

    public ItemStack ingredient(Defs.IngredientDef d, int amount, int rank) {
        ItemStack s = new ItemStack(d.item(), amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(messages.format("<!italic><#9d8cff>" + d.name(), Placeholders.create(), null));
        m.lore(List.of(messages.format("<gray>An alchemy ingredient.", Placeholders.create(), null)));
        m.getPersistentDataContainer().set(ingredientKey, PersistentDataType.STRING, d.id());
        if (rank > 0) {
            m.getPersistentDataContainer().set(rankKey, PersistentDataType.INTEGER, rank);
        }
        s.setItemMeta(m);
        return s;
    }

    public ItemStack stationItem(Station.Kind kind, int amount) {
        ItemStack s = new ItemStack(kind == Station.Kind.CAULDRON ? Material.CAULDRON : Material.BARREL, amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(messages.format(kind == Station.Kind.CAULDRON ? "<!italic><#4F8CFF>Alchemy cauldron" : "<!italic><#4F8CFF>Aging barrel", Placeholders.create(), null));
        m.lore(List.of(messages.format(kind == Station.Kind.CAULDRON ? "<gray>Place it, then add ingredients." : "<gray>Place it and age a flask inside.", Placeholders.create(), null)));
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

    public ItemStack flask(Defs.PotionDef d, int qualityRank, int doses) {
        ItemStack s = new ItemStack(Material.POTION);
        PotionMeta m = (PotionMeta) s.getItemMeta();
        m.setColor(d.color());
        Defs.Quality q = qualityAt(qualityRank);
        m.displayName(messages.format("<!italic><white>" + d.name() + " <dark_gray>(<#9d8cff>" + q.name() + "<dark_gray>)", Placeholders.create(), null));
        List<Component> lore = new ArrayList<>();
        lore.add(messages.format("<gray>Doses left: <white>" + doses, Placeholders.create(), null));
        for (Defs.Effect e : d.effects()) {
            lore.add(messages.format("<gray>" + e.type().getKey().getKey().replace('_', ' ') + " " + (e.amplifier() + 1) + " <dark_gray>- <white>" + Math.round(e.seconds() * q.duration()) + "s", Placeholders.create(), null));
        }
        if (!d.sides().isEmpty()) {
            lore.add(messages.format("<dark_red>May cause side effects", Placeholders.create(), null));
        }
        m.lore(lore);
        var pdc = m.getPersistentDataContainer();
        pdc.set(potionKey, PersistentDataType.STRING, d.id());
        pdc.set(qualityKey, PersistentDataType.INTEGER, qualityRank);
        pdc.set(dosesKey, PersistentDataType.INTEGER, doses);
        m.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        s.setItemMeta(m);
        return s;
    }

    public String potionOf(ItemStack s) {
        if (s == null || !s.hasItemMeta()) {
            return null;
        }
        return s.getItemMeta().getPersistentDataContainer().get(potionKey, PersistentDataType.STRING);
    }

    public int dosesOf(ItemStack s) {
        return s == null || !s.hasItemMeta() ? 0 : s.getItemMeta().getPersistentDataContainer().getOrDefault(dosesKey, PersistentDataType.INTEGER, 0);
    }

    public int qualityOf(ItemStack s) {
        return s == null || !s.hasItemMeta() ? 0 : s.getItemMeta().getPersistentDataContainer().getOrDefault(qualityKey, PersistentDataType.INTEGER, 0);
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
            Station s = new Station(id, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), kind, owner, Station.State.IDLE);
            stations.put(s.key(), s);
            return s;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not store a station", e);
            return null;
        }
    }

    /** Removes the station and returns whatever it held, deleting the row first so the contents exist only once. */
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
        if (s.kind == Station.Kind.CAULDRON) {
            if (s.state == Station.State.IDLE) {
                for (String c : s.contents) {
                    out.add(ItemSerializer.fromBase64(c));
                }
            }
        } else if (!s.payload.isEmpty()) {
            out.add(ItemSerializer.fromBase64(s.payload));
        }
        return out;
    }

    /** The recipe whose ingredients are exactly the contents of the cauldron, or null. */
    public Defs.RecipeDef match(List<String> refs) {
        Map<String, Integer> have = new HashMap<>();
        for (String r : refs) {
            have.merge(r, 1, Integer::sum);
        }
        for (Defs.RecipeDef r : recipes.values()) {
            if (r.ingredients().equals(have)) {
                return r;
            }
        }
        return null;
    }

    public boolean isIngredient(ItemStack s) {
        String ref = refOf(s);
        return ref != null && usable.contains(ref);
    }

    /** Adds one item to an idle cauldron and starts the brew when the contents are a full recipe. */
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
        try {
            store.save(s);
        } catch (SQLException e) {
            s.contents.remove(s.contents.size() - 1);
            plugin.getLogger().log(Level.WARNING, "Could not save a cauldron", e);
            return Add.BUSY;
        }
        hand.setAmount(hand.getAmount() - 1);
        List<String> refs = new ArrayList<>();
        int rankSum = 0;
        for (String c : s.contents) {
            ItemStack it = ItemSerializer.fromBase64(c);
            refs.add(refOf(it));
            rankSum += rankOfIngredient(it);
        }
        Defs.RecipeDef r = match(refs);
        if (r == null) {
            return Add.ADDED;
        }
        double avg = rankSum / (double) Math.max(1, refs.size());
        int rank = (int) Math.round(avg + random.nextGaussian() * settings.qualityNoise());
        s.quality = Math.max(0, Math.min(qualities.size() - 1, rank));
        s.recipe = r.id();
        s.outputs = r.flasks();
        s.readyAt = System.currentTimeMillis() + r.seconds() * 1000L;
        s.state = Station.State.BREWING;
        try {
            store.save(s);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not start a brew", e);
        }
        try {
            if (store.discover(p.getUniqueId(), r.id())) {
                messages.send(p, "recipe.discovered", Placeholders.of("name", r.name()));
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not record a recipe discovery", e);
        }
        return Add.STARTED;
    }

    /** Returns the items of an idle cauldron to the player. */
    public List<ItemStack> emptyCauldron(Station s) {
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
            plugin.getLogger().log(Level.WARNING, "Could not empty a cauldron", e);
            s.contents.addAll(out.stream().map(ItemSerializer::toBase64).toList());
            return List.of();
        }
        return out;
    }

    /** Takes one finished flask. The database row is decremented first; null when nothing was left. */
    public ItemStack takeFlask(Player p, Station s) {
        if (s.state != Station.State.READY) {
            return null;
        }
        Defs.RecipeDef r = recipes.get(s.recipe);
        Defs.PotionDef pd = r == null ? null : potions.get(r.potion());
        try {
            if (pd == null || !store.takeOutput(s.id)) {
                return null;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not take a flask", e);
            return null;
        }
        s.outputs--;
        ItemStack flask = flask(pd, s.quality, pd.doses());
        if (s.outputs <= 0) {
            s.state = Station.State.IDLE;
            s.recipe = "";
            s.contents.clear();
            s.outputs = 0;
            persist(s);
        }
        brewed++;
        store.count(p.getUniqueId(), true);
        CustomProgress.fire(p, "nexusalchemy:brew", 1, p.getLocation());
        return flask;
    }

    /** Starts aging a flask in a barrel. The flask is stored in the row before it leaves the hand. */
    public boolean age(Station s, ItemStack flask) {
        String pid = potionOf(flask);
        Defs.PotionDef pd = pid == null ? null : potions.get(pid);
        if (pd == null || pd.aging() == null || s.state != Station.State.IDLE) {
            return false;
        }
        s.payload = ItemSerializer.toBase64(flask);
        s.readyAt = System.currentTimeMillis() + pd.aging().minutes() * 60_000L;
        s.state = Station.State.AGING;
        try {
            store.save(s);
        } catch (SQLException e) {
            s.state = Station.State.IDLE;
            s.payload = "";
            plugin.getLogger().log(Level.WARNING, "Could not start aging", e);
            return false;
        }
        return true;
    }

    /** Collects the barrel. {@code early} gives the flask back unchanged; otherwise it gains quality ranks. */
    public ItemStack collect(Station s, boolean early) {
        if (s.kind != Station.Kind.BARREL || (s.state != Station.State.DONE && !(early && s.state == Station.State.AGING))) {
            return null;
        }
        ItemStack flask = ItemSerializer.fromBase64(s.payload);
        boolean aged = s.state == Station.State.DONE;
        s.payload = "";
        s.state = Station.State.IDLE;
        try {
            store.save(s);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not collect a barrel", e);
            s.payload = ItemSerializer.toBase64(flask);
            s.state = aged ? Station.State.DONE : Station.State.AGING;
            return null;
        }
        if (aged) {
            Defs.PotionDef pd = potions.get(potionOf(flask));
            if (pd != null && pd.aging() != null) {
                flask = flask(pd, Math.min(qualities.size() - 1, qualityOf(flask) + pd.aging().bonusRanks()), dosesOf(flask));
            }
        }
        return flask;
    }

    // ---- drinking

    public int sicknessOf(UUID id) {
        int[] s = sickness.get(id);
        return s == null ? 0 : s[0];
    }

    /** Drinks one dose: checks the rules, applies the effects and returns the result. The caller swaps the item. */
    public Drink drink(Player p, ItemStack flask) {
        String pid = potionOf(flask);
        Defs.PotionDef pd = pid == null ? null : potions.get(pid);
        if (pd == null) {
            return Drink.NOT_A_FLASK;
        }
        if (settings.blockInCombat() && hooks.tagged(p.getUniqueId())) {
            return Drink.COMBAT;
        }
        int[] stack = sickness.computeIfAbsent(p.getUniqueId(), k -> new int[1]);
        if (stack[0] + pd.sickness() > settings.maxSickness()) {
            return Drink.SICK;
        }
        Defs.Quality q = qualityAt(qualityOf(flask));
        for (Defs.Effect e : pd.effects()) {
            apply(p, e, q.duration());
        }
        for (Defs.Effect e : pd.sides()) {
            if (random.nextDouble() < e.chance() * q.sideChance()) {
                apply(p, e, 1.0);
                messages.send(p, "drink.side-effect");
            }
        }
        stack[0] += pd.sickness();
        sicknessAt.put(p.getUniqueId(), System.currentTimeMillis());
        drunk++;
        store.count(p.getUniqueId(), false);
        CustomProgress.fire(p, "nexusalchemy:drink", 1, p.getLocation());
        return Drink.OK;
    }

    private void apply(Player p, Defs.Effect e, double durationFactor) {
        int amp = Math.min(settings.maxAmplifier(), e.amplifier());
        int ticks = (int) Math.min(Integer.MAX_VALUE / 2, Math.round(e.seconds() * durationFactor * 20));
        p.addPotionEffect(new PotionEffect(e.type(), ticks, amp, false, true, true), false);
    }

    /** The flask after one dose: fewer doses left, or an empty bottle. */
    public ItemStack afterDose(ItemStack flask) {
        int doses = dosesOf(flask) - 1;
        if (doses <= 0) {
            return new ItemStack(Material.GLASS_BOTTLE);
        }
        Defs.PotionDef pd = potions.get(potionOf(flask));
        return flask(pd, qualityOf(flask), doses);
    }

    public Map<String, Defs.RecipeDef> visibleRecipes(Set<String> known) {
        Map<String, Defs.RecipeDef> out = new LinkedHashMap<>();
        for (Defs.RecipeDef r : recipes.values()) {
            if (!r.hidden() || known.contains(r.id())) {
                out.put(r.id(), r);
            }
        }
        return out;
    }
}
