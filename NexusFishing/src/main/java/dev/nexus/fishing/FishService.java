package dev.nexus.fishing;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Catch tables, baits, records, the collection log and tournaments. */
public final class FishService {

    public record Result(FishDef def, double size, double weight, ItemStack item, boolean baitUsed, FishStore.CatchResult stored) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final FishStore store;
    private final MessageBundle messages;
    private final Random random;
    private final NamespacedKey fishKey;
    private final NamespacedKey sizeKey;
    private final NamespacedKey weightKey;
    private final NamespacedKey baitKey;
    private final NamespacedKey catcherKey;

    private volatile Map<String, FishDef> fish;
    private volatile Map<String, BaitDef> baits;
    private volatile FishSettings settings;
    private volatile FishHooks hooks = FishHooks.none();
    private volatile ConfigurationSection prizeConfig;
    private volatile ConfigurationSection milestoneConfig;
    private volatile Tournament tournament;
    private BukkitTask ticker;
    private long catches;
    private long baitUsed;

    public FishService(Plugin plugin, NexusAPI nexus, FishStore store, MessageBundle messages, Map<String, FishDef> fish, Map<String, BaitDef> baits,
                       FishSettings settings, Random random) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.fish = fish;
        this.baits = baits;
        this.settings = settings;
        this.random = random;
        this.fishKey = new NamespacedKey(plugin, "fish");
        this.sizeKey = new NamespacedKey(plugin, "size");
        this.weightKey = new NamespacedKey(plugin, "weight");
        this.baitKey = new NamespacedKey(plugin, "bait");
        this.catcherKey = new NamespacedKey(plugin, "catcher");
    }

    public void hooks(FishHooks hooks) {
        this.hooks = hooks;
    }

    public void update(Map<String, FishDef> fish, Map<String, BaitDef> baits, FishSettings settings, ConfigurationSection prizes, ConfigurationSection milestones) {
        this.fish = fish;
        this.baits = baits;
        this.settings = settings;
        this.prizeConfig = prizes;
        this.milestoneConfig = milestones;
    }

    public Map<String, FishDef> fish() {
        return fish;
    }

    public Map<String, BaitDef> baits() {
        return baits;
    }

    public FishSettings settings() {
        return settings;
    }

    public FishStore store() {
        return store;
    }

    public FishHooks seasons() {
        return hooks;
    }

    public Tournament tournament() {
        return tournament;
    }

    public long catches() {
        return catches;
    }

    public long baitUsed() {
        return baitUsed;
    }

    // ---- lifecycle

    public void start() throws SQLException {
        FishStore.TournamentRow row = store.activeTournament();
        if (row != null) {
            Tournament.Scoring sc = Tournament.Scoring.parse(row.scoring());
            if (sc != null) {
                Tournament t = new Tournament(row.id(), sc, row.startedAt(), row.endsAt());
                for (FishStore.ScoreRow s : store.scores(row.id())) {
                    t.load(s.player(), s.score(), s.catches());
                }
                tournament = t;
            }
        }
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    // ---- items

    public ItemStack fishItem(FishDef d, double size, double weight, UUID catcher) {
        ItemStack s = new ItemStack(d.item());
        ItemMeta m = s.getItemMeta();
        m.displayName(messages.format("<!italic>" + d.rarity().color() + d.name(), Placeholders.create(), null));
        m.lore(List.of(
                messages.format("<gray>Rarity: " + d.rarity().color() + d.rarity().display(), Placeholders.create(), null),
                messages.format("<gray>Length: <white>" + size + " cm", Placeholders.create(), null),
                messages.format("<gray>Weight: <white>" + weight + " kg", Placeholders.create(), null)));
        var pdc = m.getPersistentDataContainer();
        pdc.set(fishKey, PersistentDataType.STRING, d.id());
        pdc.set(sizeKey, PersistentDataType.DOUBLE, size);
        pdc.set(weightKey, PersistentDataType.DOUBLE, weight);
        if (catcher != null) {
            pdc.set(catcherKey, PersistentDataType.STRING, catcher.toString());
        }
        s.setItemMeta(m);
        return s;
    }

    public ItemStack baitItem(BaitDef b, int amount) {
        ItemStack s = new ItemStack(b.item(), amount);
        ItemMeta m = s.getItemMeta();
        m.displayName(messages.format("<!italic><#FFB84D>" + b.name(), Placeholders.create(), null));
        m.lore(List.of(messages.format("<gray>Hold in your off hand while fishing.", Placeholders.create(), null)));
        m.getPersistentDataContainer().set(baitKey, PersistentDataType.STRING, b.id());
        s.setItemMeta(m);
        return s;
    }

    public String fishOf(ItemStack s) {
        return tag(s, fishKey);
    }

    public String baitOf(ItemStack s) {
        return tag(s, baitKey);
    }

    public double weightOf(ItemStack s) {
        if (s == null || !s.hasItemMeta()) {
            return 0;
        }
        return s.getItemMeta().getPersistentDataContainer().getOrDefault(weightKey, PersistentDataType.DOUBLE, 0.0);
    }

    public double sizeOf(ItemStack s) {
        if (s == null || !s.hasItemMeta()) {
            return 0;
        }
        return s.getItemMeta().getPersistentDataContainer().getOrDefault(sizeKey, PersistentDataType.DOUBLE, 0.0);
    }

    private static String tag(ItemStack s, NamespacedKey k) {
        if (s == null || !s.hasItemMeta()) {
            return null;
        }
        return s.getItemMeta().getPersistentDataContainer().get(k, PersistentDataType.STRING);
    }

    /** Money a caught fish is worth: base value scaled by how big it is for its kind. */
    public double valueOf(ItemStack s) {
        FishDef d = fish.get(fishOf(s));
        if (d == null) {
            return 0;
        }
        double rel = Math.min(1.0, sizeOf(s) / Math.max(1, d.maxSize()));
        return Math.round(d.value() * (0.5 + rel) * settings.sellMultiplier() * 100.0) / 100.0;
    }

    // ---- casting

    public int depthAt(Location hook) {
        int n = 0;
        Block b = hook.getBlock();
        while (n < 16 && b.getType() == org.bukkit.Material.WATER) {
            n++;
            b = b.getRelative(0, -1, 0);
        }
        return n;
    }

    /** The bait in the off hand, or null. */
    public BaitDef baitIn(Player p) {
        String id = baitOf(p.getInventory().getItemInOffHand());
        return id == null ? null : baits.get(id);
    }

    public Cast cast(Player p, Location hook, BaitDef bait) {
        World w = hook.getWorld();
        String biome = hook.getBlock().getBiome().getKey().getKey();
        boolean salt = biome.contains("ocean") || biome.contains("beach");
        long t = w.getTime() % 24000;
        double luck = 0;
        var rod = p.getInventory().getItemInMainHand();
        if (rod.getType() == org.bukkit.Material.FISHING_ROD) {
            luck += rod.getEnchantmentLevel(Enchantment.LUCK_OF_THE_SEA);
        }
        var attr = p.getAttribute(Attribute.LUCK);
        if (attr != null) {
            luck += attr.getValue();
        }
        if (bait != null) {
            luck += bait.luck();
        }
        Set<String> regions = new HashSet<>();
        double rareBoost = 1.0;
        boolean boost = false;
        if (nexus.regions().available()) {
            for (var r : nexus.regions().regionsAt(hook)) {
                regions.add(r.id());
                Hotspot h = settings.hotspots().get(r.id());
                if (h != null) {
                    luck += h.luck();
                    rareBoost *= Math.max(0, h.rareBoost());
                    boost = true;
                }
            }
        }
        luck *= hooks.luckModifier(w.getName());
        return new Cast(biome, salt, t >= 13000 && t < 23000, w.hasStorm(), hooks.season(w.getName()), depthAt(hook), bait == null ? null : bait.id(), luck, boost, rareBoost, regions);
    }

    public FishDef pick(Cast c) {
        return FishPicker.pick(fish.values(), c, random);
    }

    public double rollSize(FishDef d) {
        return FishPicker.rollSize(d, random);
    }

    public double weightFor(FishDef d, double size) {
        return FishPicker.weightKg(d, size, settings.weightFactor());
    }

    /** Spends one bait from the off hand. Called once per catch that used it. */
    public boolean spendBait(Player p, BaitDef bait) {
        ItemStack off = p.getInventory().getItemInOffHand();
        if (!bait.id().equals(baitOf(off))) {
            return false;
        }
        if (off.getAmount() <= 1) {
            p.getInventory().setItemInOffHand(null);
        } else {
            off.setAmount(off.getAmount() - 1);
        }
        baitUsed++;
        return true;
    }

    // ---- recording

    /** Stores the catch, scores the tournament and checks collection milestones. Messages go to the player when the writes are done. */
    public void caught(Player p, FishDef d, double size, double weight) {
        catches++;
        UUID id = p.getUniqueId();
        Tournament t = tournament;
        if (t != null && System.currentTimeMillis() < t.endsAt) {
            Tournament.Score s = t.add(id, weight, d.rarity());
            store.saveScore(t.id, id, s.value, s.catches);
        }
        CustomProgress.fire(p, "nexusfishing:catch", 1, p.getLocation());
        if (d.rarity().luckApplies()) {
            CustomProgress.fire(p, "nexusfishing:rare", 1, p.getLocation());
        }
        store.recordCatch(id, d.id(), size, weight, System.currentTimeMillis()).thenAccept(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(id);
            if (online == null) {
                return;
            }
            Placeholders ph = Placeholders.create().add("name", d.name()).add("size", size).add("weight", weight).parsed("rarity", d.rarity().color() + d.rarity().display());
            if (r.newSpecies()) {
                messages.send(online, "catch.new-species", ph);
            } else if (r.newRecord() && settings.announceRecords()) {
                messages.send(online, "catch.new-record", ph);
            }
            milestones(online, r.species());
        })).exceptionally(ex -> {
            plugin.getLogger().log(Level.WARNING, "Could not store a catch", ex);
            return null;
        });
    }

    private void milestones(Player p, int species) {
        ConfigurationSection m = milestoneConfig;
        if (m == null) {
            return;
        }
        for (String key : m.getKeys(false)) {
            int need;
            try {
                need = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                continue;
            }
            if (species < need) {
                continue;
            }
            ConfigurationSection reward = m.getConfigurationSection(key + ".reward");
            if (reward == null) {
                continue;
            }
            UUID id = p.getUniqueId();
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    if (nexus.once().claim("fishing-collection", id + ":" + need, id.toString())) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            Player online = Bukkit.getPlayer(id);
                            if (online != null) {
                                RewardBundle.parse(reward, plugin.getLogger()).give(nexus, online, RewardBundle.Overflow.DROP, Placeholders.of("species", need));
                                messages.send(online, "collection.milestone", Placeholders.of("species", need));
                            }
                        });
                    }
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "Could not check a collection milestone", e);
                }
            });
        }
    }

    // ---- tournaments

    public Tournament startTournament(Tournament.Scoring scoring, int minutes) throws SQLException {
        if (tournament != null) {
            return null;
        }
        long now = System.currentTimeMillis();
        long ends = now + minutes * 60_000L;
        long id = store.startTournament(scoring.name(), now, ends);
        tournament = new Tournament(id, scoring, now, ends);
        messages.broadcast("tournament.started", Placeholders.create().add("scoring", scoring.name().toLowerCase()).add("minutes", minutes));
        return tournament;
    }

    private void tick() {
        Tournament t = tournament;
        if (t != null && System.currentTimeMillis() >= t.endsAt) {
            endTournament();
        }
    }

    /** Ends the running tournament and hands out prizes to whoever is online; the rest get them on join. */
    public boolean endTournament() {
        Tournament t = tournament;
        if (t == null) {
            return false;
        }
        tournament = null;
        List<UUID> ranked = new ArrayList<>();
        for (var e : t.standings()) {
            ranked.add(e.getKey());
        }
        store.finish(t.id, ranked).whenComplete((closed, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Could not close the tournament", error);
                if (tournament == null) {
                    tournament = t; // try again on the next tick
                }
            } else if (closed) {
                announceEnd(ranked);
            }
        }));
        return true;
    }

    private void announceEnd(List<UUID> ranked) {
        String winner = ranked.isEmpty() ? "nobody" : String.valueOf(Bukkit.getOfflinePlayer(ranked.get(0)).getName());
        messages.broadcast("tournament.ended", Placeholders.of("winner", winner));
        for (UUID u : ranked) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
                deliverPrizes(p);
            }
        }
    }

    /** Gives any unclaimed tournament prizes. Safe to call at any time: each prize row is claimed once. */
    public void deliverPrizes(Player p) {
        UUID id = p.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<FishStore.Prize> won;
            try {
                won = store.claimPrizes(id);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not read tournament prizes", e);
                return;
            }
            if (won.isEmpty()) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player online = Bukkit.getPlayer(id);
                if (online == null) {
                    store.releasePrizes(id, won); // left before delivery: give them on the next join
                    return;
                }
                for (FishStore.Prize prize : won) {
                    ConfigurationSection s = prizeConfig == null ? null : prizeConfig.getConfigurationSection(String.valueOf(prize.rank()));
                    if (s == null && prizeConfig != null) {
                        s = prizeConfig.getConfigurationSection("other");
                    }
                    if (s != null) {
                        RewardBundle.parse(s, plugin.getLogger()).give(nexus, online, RewardBundle.Overflow.DROP, Placeholders.of("rank", prize.rank()));
                        messages.send(online, "tournament.prize", Placeholders.of("rank", prize.rank()));
                    }
                }
            });
        });
    }

    public void shutdown() {
        stop();
    }
}
