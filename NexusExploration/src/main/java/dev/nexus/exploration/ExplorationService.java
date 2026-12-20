package dev.nexus.exploration;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.exploration.event.DiscoveryEvent;
import dev.nexus.structures.Placement;
import dev.nexus.structures.Poi;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Discoveries, codex pages and relics. Discovering and claiming are decided by the database, not by this server's memory. */
public final class ExplorationService {

    /** What one player has found, kept while they are online. */
    public static final class PlayerData {
        final Map<String, ExplorationStore.Found> found = new ConcurrentHashMap<>();
        final Set<String> pages = ConcurrentHashMap.newKeySet();
        volatile boolean loaded;
        Location lastCheck;
    }

    public record RelicState(Catalog.RelicDef def, ExplorationStore.RelicRow row) {
        public boolean bound() {
            return row != null;
        }

        public boolean claimed() {
            return row != null && row.claimed();
        }
    }

    public enum ClaimResult { OK, NOT_BOUND, TAKEN, LOADING }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ExplorationStore store;
    private volatile Catalog catalog;
    private volatile ExplorationSettings settings;
    private volatile StructuresHook structures;
    private final Map<UUID, PlayerData> data = new ConcurrentHashMap<>();
    private final Map<String, ExplorationStore.RelicRow> relicRows = new ConcurrentHashMap<>();
    private final NamespacedKey relicKey;
    private dev.nexus.core.message.MessageBundle messages;
    private long discoveriesMade;

    public ExplorationService(Plugin plugin, NexusAPI nexus, ExplorationStore store, Catalog catalog, ExplorationSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.catalog = catalog;
        this.settings = settings;
        this.relicKey = new NamespacedKey(plugin, "relic");
    }

    public void update(Catalog catalog, ExplorationSettings settings) {
        this.catalog = catalog;
        this.settings = settings;
    }

    public void messages(dev.nexus.core.message.MessageBundle bundle) {
        this.messages = bundle;
    }

    public NexusAPI nexusApi() {
        return nexus;
    }

    public Catalog catalog() {
        return catalog;
    }

    public ExplorationSettings settings() {
        return settings;
    }

    public ExplorationStore store() {
        return store;
    }

    public void structures(StructuresHook hook) {
        this.structures = hook;
    }

    public StructuresHook structures() {
        return structures;
    }

    public long discoveriesMade() {
        return discoveriesMade;
    }

    // ------------------------------------------------------------------ player data

    public CompletableFuture<Void> load(Player player) {
        UUID id = player.getUniqueId();
        PlayerData d = data.computeIfAbsent(id, k -> new PlayerData());
        return store.load(id).thenAccept(l -> {
            d.found.putAll(l.found);
            d.pages.addAll(l.pages);
            d.loaded = true;
        });
    }

    public void unload(UUID id) {
        data.remove(id);
    }

    public boolean loaded(UUID id) {
        PlayerData d = data.get(id);
        return d != null && d.loaded;
    }

    public boolean has(UUID id, String key) {
        PlayerData d = data.get(id);
        return d != null && d.found.containsKey(key.toLowerCase(Locale.ROOT));
    }

    public Set<String> discovered(UUID id) {
        PlayerData d = data.get(id);
        return d == null ? Set.of() : Set.copyOf(d.found.keySet());
    }

    public Optional<ExplorationStore.Found> foundAt(UUID id, String key) {
        PlayerData d = data.get(id);
        return d == null ? Optional.empty() : Optional.ofNullable(d.found.get(key.toLowerCase(Locale.ROOT)));
    }

    public List<ExplorationStore.Found> foundList(UUID id) {
        PlayerData d = data.get(id);
        List<ExplorationStore.Found> out = d == null ? new ArrayList<>() : new ArrayList<>(d.found.values());
        out.sort(Comparator.comparingLong(ExplorationStore.Found::at));
        return out;
    }

    public PlayerData rawData(UUID id) {
        return data.get(id);
    }

    public boolean pageDone(UUID id, String page) {
        PlayerData d = data.get(id);
        return d != null && d.pages.contains(page);
    }

    /** Found and total entries of a page for a player. */
    public int[] progress(UUID id, Catalog.Page page) {
        int found = 0;
        for (Catalog.Entry e : page.entries()) {
            if (has(id, e.key())) {
                found++;
            }
        }
        return new int[]{found, page.entries().size()};
    }

    public int codexTotal() {
        return catalog.allEntries().size();
    }

    public int codexFound(UUID id) {
        int n = 0;
        for (Catalog.Entry e : catalog.allEntries()) {
            if (has(id, e.key())) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ discovering

    /**
     * Records a discovery. Returns false when the player had it already or their data is not loaded yet. The first server to write
     * the row wins; a second server learning the player had it already stays quiet.
     */
    public boolean discover(Player player, String rawKey, Location where) {
        String key = rawKey.toLowerCase(Locale.ROOT);
        if (!key.matches("[a-z0-9_.:/-]{3,100}")) {
            throw new IllegalArgumentException("discovery keys are 3 to 100 characters of letters, digits and _.:/-");
        }
        PlayerData d = data.get(player.getUniqueId());
        if (d == null || !d.loaded) {
            return false;
        }
        Location at = where == null ? player.getLocation() : where;
        ExplorationStore.Found found = new ExplorationStore.Found(key, System.currentTimeMillis(), at.getWorld() == null ? "" : at.getWorld().getName(),
                at.getBlockX(), at.getBlockY(), at.getBlockZ());
        if (d.found.putIfAbsent(key, found) != null) {
            return false;
        }
        store.addDiscovery(player.getUniqueId(), found).thenAccept(created -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!created) {
                return; // another server recorded it first and told the player
            }
            announce(player, found);
        })).exceptionally(t -> {
            d.found.remove(key);
            plugin.getLogger().warning("Could not save discovery " + key + ": " + t.getMessage());
            return null;
        });
        return true;
    }

    private void announce(Player player, ExplorationStore.Found found) {
        discoveriesMade++;
        String category = found.key().contains(":") ? found.key().substring(0, found.key().indexOf(':')) : "misc";
        if (player.isOnline()) {
            if (settings.announce()) {
                var ph = Placeholders.create().parsed("name", displayName(found.key())).add("category", category);
                player.sendActionBar(messages.get("discovered-bar", ph, player));
                messages.send(player, "discovered", ph);
                nexus.sounds().play(player, settings.sound());
            }
            Bukkit.getPluginManager().callEvent(new DiscoveryEvent(player, found.key(), category));
            try {
                Location loc = player.getLocation();
                CustomProgress.fire(player, "nexusexploration:discover", 1, loc);
                CustomProgress.fire(player, "nexusexploration:" + category, 1, loc);
            } catch (IllegalArgumentException ignored) {
                // a category with characters the progress id cannot hold: the plain discover event above still fired
            }
        }
        checkPages(player, found.key());
    }

    private void checkPages(Player player, String key) {
        for (Catalog.Page page : catalog.pagesWith(key)) {
            int[] p = progress(player.getUniqueId(), page);
            PlayerData d = data.get(player.getUniqueId());
            if (p[0] < p[1] || d == null || d.pages.contains(page.id())) {
                continue;
            }
            d.pages.add(page.id());
            store.completePage(player.getUniqueId(), page.id()).thenAccept(first -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (!first || !player.isOnline()) {
                    return;
                }
                var ph = Placeholders.create().parsed("page", page.name());
                messages.send(player, "page-complete", ph);
                if (!page.reward().isEmpty()) {
                    page.reward().give(nexus, player, dev.nexus.core.reward.RewardBundle.Overflow.DROP, ph);
                }
                try {
                    CustomProgress.fire(player, "nexusexploration:page", 1, player.getLocation());
                } catch (IllegalArgumentException ignored) {
                    // unreachable for a fixed id
                }
            }));
        }
    }

    /** The text shown for a key: the codex entry, else the structure's own name, else the key made readable. */
    public String displayName(String key) {
        Catalog.Entry e = catalog.entry(key);
        if (e != null) {
            return e.name();
        }
        StructuresHook hook = structures;
        if (hook != null && key.startsWith("structure:")) {
            String n = hook.templateName(key.substring(10));
            if (n != null) {
                return n;
            }
        }
        if (key.startsWith("relic:")) {
            Catalog.RelicDef r = catalog.relic(key.substring(6));
            if (r != null) {
                return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(
                        net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(r.name()));
            }
        }
        return pretty(key.substring(key.lastIndexOf(':') + 1));
    }

    public static String pretty(String s) {
        StringBuilder sb = new StringBuilder();
        for (String part : s.replace('-', ' ').replace('_', ' ').split(" ")) {
            if (!part.isEmpty()) {
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1)).append(' ');
            }
        }
        return sb.toString().trim();
    }

    /** Looks at where a player stands: biome, deep underground, landmarks and the points of interest of placed structures. */
    public void check(Player player) {
        PlayerData d = data.get(player.getUniqueId());
        if (d == null || !d.loaded) {
            return;
        }
        Location loc = player.getLocation();
        if (loc.getWorld() == null || settings.disabledWorlds().contains(loc.getWorld().getName())) {
            return;
        }
        if (d.lastCheck != null && d.lastCheck.getWorld() == loc.getWorld() && d.lastCheck.distanceSquared(loc) < settings.minMove() * settings.minMove()) {
            return;
        }
        d.lastCheck = loc.clone();
        if (settings.biomes()) {
            String biome = biomeKey(loc);
            if (!settings.ignoredBiomes().contains(biome)) {
                discover(player, "biome:" + biome, loc);
            }
        }
        if (settings.caves() && loc.getBlockY() <= settings.caveDepth() && loc.getBlock().getLightFromSky() == 0) {
            discover(player, "cave:deep", loc);
        }
        for (Catalog.Entry e : catalog.landmarks()) {
            if (!has(player.getUniqueId(), e.key()) && e.landmark().contains(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ())) {
                discover(player, e.key(), loc);
            }
        }
        StructuresHook hook = structures;
        if (hook != null && settings.structures()) {
            for (Poi poi : hook.poiNear(loc, 160)) {
                if (poi.distanceSquaredXZ(loc.getX(), loc.getZ()) <= (double) poi.radius() * poi.radius() && Math.abs(loc.getY() - poi.y()) <= 48) {
                    discover(player, poi.key(), new Location(loc.getWorld(), poi.x(), poi.y(), poi.z()));
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    static String biomeKey(Location loc) {
        return loc.getBlock().getBiome().getKey().getKey().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ relics

    public CompletableFuture<Void> loadRelics() {
        return store.relics().thenAccept(rows -> {
            relicRows.clear();
            for (ExplorationStore.RelicRow r : rows) {
                relicRows.put(r.id(), r);
            }
        });
    }

    public List<RelicState> relics() {
        List<RelicState> out = new ArrayList<>();
        for (Catalog.RelicDef def : catalog.relics()) {
            out.add(new RelicState(def, relicRows.get(def.id())));
        }
        return out;
    }

    /** Binds fixed-location relics and ones that wait for a structure of their template. */
    public void bindRelics() {
        StructuresHook hook = structures;
        for (Catalog.RelicDef def : catalog.relics()) {
            if (relicRows.containsKey(def.id())) {
                continue;
            }
            if (def.fixed()) {
                bind(def.id(), def.world(), def.x(), def.y(), def.z(), 0);
            } else if (hook != null && !def.structure().isBlank()) {
                for (Placement p : hook.placements()) {
                    if (p.standing() && p.template().equals(def.structure()) && !isBoundTo(p.id())) {
                        Optional<int[]> spot = hook.spot(p, def.poi());
                        if (spot.isPresent()) {
                            bind(def.id(), p.world(), spot.get()[0], spot.get()[1], spot.get()[2], p.id());
                            break;
                        }
                    }
                }
            }
        }
    }

    private boolean isBoundTo(long placementId) {
        return relicRows.values().stream().anyMatch(r -> r.placementId() == placementId);
    }

    public CompletableFuture<Boolean> bind(String id, String world, int x, int y, int z, long placementId) {
        ExplorationStore.RelicRow row = new ExplorationStore.RelicRow(id, world, x, y, z, placementId, null, null, 0);
        if (relicRows.putIfAbsent(id, row) != null) {
            return CompletableFuture.completedFuture(false);
        }
        return store.bindRelic(id, world, x, y, z, placementId).thenApply(created -> {
            if (!created) {
                loadRelics();
            }
            return created;
        });
    }

    public void placementRemoved(long placementId) {
        relicRows.values().removeIf(r -> r.placementId() == placementId && !r.claimed());
        store.unbindUnclaimedOf(placementId);
    }

    public CompletableFuture<Boolean> unbind(String id) {
        relicRows.remove(id);
        return store.unbindRelic(id).thenApply(n -> n > 0);
    }

    public CompletableFuture<Boolean> release(String id) {
        ExplorationStore.RelicRow old = relicRows.get(id);
        if (old != null) {
            relicRows.put(id, new ExplorationStore.RelicRow(old.id(), old.world(), old.x(), old.y(), old.z(), old.placementId(), null, null, 0));
        }
        return store.releaseRelic(id).thenApply(n -> n > 0);
    }

    /** The unclaimed relic bound to a block, if any. */
    public Optional<Catalog.RelicDef> relicAt(String world, int x, int y, int z) {
        for (ExplorationStore.RelicRow r : relicRows.values()) {
            if (!r.claimed() && r.world().equals(world) && r.x() == x && r.z() == z && Math.abs(r.y() - y) <= 1) {
                return Optional.ofNullable(catalog.relic(r.id()));
            }
        }
        return Optional.empty();
    }

    public List<ExplorationStore.RelicRow> unclaimedNear(String world, double x, double z, double radius) {
        List<ExplorationStore.RelicRow> out = new ArrayList<>();
        for (ExplorationStore.RelicRow r : relicRows.values()) {
            double dx = r.x() + 0.5 - x;
            double dz = r.z() + 0.5 - z;
            if (!r.claimed() && r.world().equals(world) && dx * dx + dz * dz <= radius * radius) {
                out.add(r);
            }
        }
        return out;
    }

    /** Tries to take a relic. The database update is the decision; the item is created only for the winner. */
    public CompletableFuture<ClaimResult> claim(Player player, String relicId) {
        ExplorationStore.RelicRow row = relicRows.get(relicId);
        Catalog.RelicDef def = catalog.relic(relicId);
        if (row == null || def == null) {
            return CompletableFuture.completedFuture(ClaimResult.NOT_BOUND);
        }
        if (!loaded(player.getUniqueId())) {
            return CompletableFuture.completedFuture(ClaimResult.LOADING);
        }
        return store.claimRelic(relicId, player.getUniqueId(), player.getName()).thenApply(won -> {
            if (!won) {
                loadRelics();
                return ClaimResult.TAKEN;
            }
            relicRows.put(relicId, new ExplorationStore.RelicRow(row.id(), row.world(), row.x(), row.y(), row.z(), row.placementId(), player.getUniqueId(),
                    player.getName(), System.currentTimeMillis()));
            return ClaimResult.OK;
        });
    }

    /** Gives the relic item to the winner (call on the main thread). */
    public void deliver(Player player, Catalog.RelicDef def) {
        ItemStack item = relicItem(def, player.getName());
        for (ItemStack rest : player.getInventory().addItem(item).values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), rest);
        }
        discover(player, "relic:" + def.id(), player.getLocation());
        try {
            CustomProgress.fire(player, "nexusexploration:relic", 1, player.getLocation());
        } catch (IllegalArgumentException ignored) {
            // unreachable for a fixed id
        }
    }

    public ItemStack relicItem(Catalog.RelicDef def, String finder) {
        var ph = Placeholders.create().add("finder", finder == null ? "" : finder);
        ItemStack item = dev.nexus.core.item.ItemBuilder.of(def.material()).name(def.name(), ph)
                .lore(def.lore(), ph).addLore(List.of("", "<dark_gray>Relic"), ph).glow(true).build();
        var meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(relicKey, PersistentDataType.STRING, def.id());
        item.setItemMeta(meta);
        return item;
    }

    public String relicIdOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer().get(relicKey, PersistentDataType.STRING);
    }

    public NamespacedKey relicKey() {
        return relicKey;
    }

    public Map<String, Integer> statsByCategory(UUID id) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String k : discovered(id)) {
            out.merge(k.contains(":") ? k.substring(0, k.indexOf(':')) : "misc", 1, Integer::sum);
        }
        return out;
    }
}
