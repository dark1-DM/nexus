package dev.nexus.forge;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The forge rules: appraisal, upgrades, reforging, sockets, salvage and repair. All actions work on the item in the
 * player's main hand and run on the main thread, so the check, the payment and the change to the item happen in one go.
 * Other plugins read item state through {@link #state(ItemStack)}.
 */
public final class ForgeService {

    public enum Outcome {
        SUCCESS, KEPT, DOWNGRADED, BROKEN, SAVED, NOT_FORGEABLE, MAX_LEVEL, NO_MONEY, NO_MATERIAL, NO_ECONOMY, NO_STATION, STALE,
        NO_GEM, WRONG_GEM, NO_SOCKET, NO_CHARM, NOTHING_TO_DO, EMPTY_SOCKETS
    }

    public record Attempt(Outcome outcome, int level, double chance, double cost) {
        public boolean ok() {
            return outcome == Outcome.SUCCESS || outcome == Outcome.KEPT || outcome == Outcome.DOWNGRADED || outcome == Outcome.BROKEN || outcome == Outcome.SAVED;
        }
    }

    /** What an upgrade of the held item would cost and how likely it is, shown before every attempt. */
    public record Odds(int level, double chance, double pityBonus, double money, int materials, ForgeSettings.Failure failure, boolean maxed) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ForgeStore store;
    private final ItemCodec codec;
    private final NamespacedKey gemKey;
    private final NamespacedKey charmKey;
    private final Map<UUID, Integer> pity = new ConcurrentHashMap<>();
    private volatile ForgeSettings settings;
    private volatile ConfigFile config;

    public ForgeService(Plugin plugin, NexusAPI nexus, ForgeStore store, ForgeSettings settings, ConfigFile config,
                        java.util.function.Function<ItemStack, String> itemId) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.settings = settings;
        this.config = config;
        this.codec = new ItemCodec(plugin, () -> this.settings, () -> this.config, itemId);
        this.gemKey = new NamespacedKey(plugin, "gem");
        this.charmKey = new NamespacedKey(plugin, "charm");
    }

    public void update(ForgeSettings settings, ConfigFile config) {
        this.settings = settings;
        this.config = config;
    }

    public ForgeSettings settings() {
        return settings;
    }

    public ItemCodec codec() {
        return codec;
    }

    public ForgeStore store() {
        return store;
    }

    public ForgeState state(ItemStack stack) {
        return codec.read(stack);
    }

    public boolean forgeable(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && ForgeCategory.of(stack.getType()) != null && stack.getAmount() == 1;
    }

    // ---- pity ----

    /** Loads a player's failed-upgrade counter; call off the main thread. */
    public void loadPity(UUID player) {
        try {
            // an upgrade may have counted while this was loading; that newer value wins
            pity.putIfAbsent(player, store.fails(player));
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not load the forge counter of " + player + ": " + e.getMessage());
        }
    }

    public void forget(UUID player) {
        pity.remove(player);
    }

    public int fails(UUID player) {
        return pity.getOrDefault(player, 0);
    }

    // ---- appraisal ----

    /** Gives an item its quality, sockets and modifiers the first time it is seen at the forge. Returns the (new) state. */
    public ForgeState appraise(ItemStack stack) {
        ForgeState state = codec.read(stack);
        if (state.appraised() || !forgeable(stack)) {
            return state;
        }
        ForgeSettings s = settings;
        ForgeCategory cat = ForgeCategory.of(stack.getType());
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int total = 0;
        for (ForgeSettings.Quality q : s.qualities()) {
            total += q.weight();
        }
        int roll = rnd.nextInt(total);
        ForgeSettings.Quality picked = s.qualities().get(0);
        for (ForgeSettings.Quality q : s.qualities()) {
            roll -= q.weight();
            if (roll < 0) {
                picked = q;
                break;
            }
        }
        int sockets = cat == ForgeCategory.TOOL ? 0 : rnd.nextInt(Math.min(picked.sockets(), s.maxSockets().getOrDefault(cat, 0)) + 1);
        ForgeState next = state.appraisedAs(picked.id(), sockets).withMods(rollMods(cat, picked.modifiers()));
        codec.write(stack, next);
        return codec.read(stack);
    }

    private List<ForgeState.Mod> rollMods(ForgeCategory cat, int count) {
        List<ForgeSettings.ModDef> pool = new ArrayList<>();
        for (ForgeSettings.ModDef d : settings.mods()) {
            if (d.category() == cat) {
                pool.add(d);
            }
        }
        List<ForgeState.Mod> out = new ArrayList<>();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < count && !pool.isEmpty(); i++) {
            int total = pool.stream().mapToInt(ForgeSettings.ModDef::weight).sum();
            int roll = rnd.nextInt(total);
            for (ForgeSettings.ModDef d : pool) {
                roll -= d.weight();
                if (roll < 0) {
                    out.add(new ForgeState.Mod(d.id(), rnd.nextDouble()));
                    pool.remove(d);
                    break;
                }
            }
        }
        return out;
    }

    // ---- upgrade ----

    public Odds odds(Player player, ItemStack stack) {
        ForgeState state = codec.read(stack);
        ForgeSettings s = settings;
        int level = state.level();
        boolean maxed = level >= s.maxLevel();
        double bonus = Math.min(s.pityCap(), fails(player.getUniqueId()) * s.pityPerFail());
        double chance = Math.min(100, s.chanceAt(level) + (maxed ? 0 : bonus));
        return new Odds(level, chance, maxed ? 0 : bonus, s.moneyAt(level), s.materialPerLevel() * (level + 1), s.failureAt(level), maxed);
    }

    public Attempt upgrade(Player player, String expectedRev, boolean protect) {
        return settled(player, upgradeChecked(player, expectedRev, protect));
    }

    private Attempt upgradeChecked(Player player, String expectedRev, boolean protect) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        Attempt early = precheck(player, stack, expectedRev);
        if (early != null) {
            return early;
        }
        ForgeState state = appraise(stack);
        if (state.level() >= settings.maxLevel()) {
            return new Attempt(Outcome.MAX_LEVEL, state.level(), 0, 0);
        }
        Odds odds = odds(player, stack);
        int charmSlot = -1;
        if (protect) {
            charmSlot = findCharm(player);
            if (charmSlot < 0) {
                return new Attempt(Outcome.NO_CHARM, state.level(), odds.chance(), 0);
            }
        }
        Outcome pay = pay(player, odds.money(), settings.upgradeMaterial(), odds.materials());
        if (pay != null) {
            return new Attempt(pay, state.level(), odds.chance(), 0);
        }
        UUID id = player.getUniqueId();
        boolean success = ThreadLocalRandom.current().nextDouble(100) < odds.chance();
        int from = state.level();
        String item = stack.getType().name();
        if (success) {
            codec.write(stack, state.withLevel(from + 1));
            player.getInventory().setItemInMainHand(stack);
            setFails(id, 0);
            store.record(id, "upgrade", item, from, from + 1, "success", odds.chance(), odds.money());
            return new Attempt(Outcome.SUCCESS, from + 1, odds.chance(), odds.money());
        }
        setFails(id, fails(id) + 1);
        ForgeSettings.Failure failure = odds.failure();
        if (failure != ForgeSettings.Failure.NONE && protect) {
            ItemStack charm = player.getInventory().getItem(charmSlot);
            charm.setAmount(charm.getAmount() - 1);
            player.getInventory().setItem(charmSlot, charm.getAmount() <= 0 ? null : charm);
            store.record(id, "upgrade", item, from, from, "saved", odds.chance(), odds.money());
            return new Attempt(Outcome.SAVED, from, odds.chance(), odds.money());
        }
        switch (failure) {
            case BREAK -> {
                player.getInventory().setItemInMainHand(null);
                store.record(id, "upgrade", item, from, 0, "broken", odds.chance(), odds.money());
                return new Attempt(Outcome.BROKEN, 0, odds.chance(), odds.money());
            }
            case DOWNGRADE -> {
                codec.write(stack, state.withLevel(Math.max(0, from - 1)));
                player.getInventory().setItemInMainHand(stack);
                store.record(id, "upgrade", item, from, from - 1, "downgraded", odds.chance(), odds.money());
                return new Attempt(Outcome.DOWNGRADED, from - 1, odds.chance(), odds.money());
            }
            default -> {
                // the attempt is still written to the item so its revision changes and old menus cannot replay it
                codec.write(stack, state);
                player.getInventory().setItemInMainHand(stack);
                store.record(id, "upgrade", item, from, from, "kept", odds.chance(), odds.money());
                return new Attempt(Outcome.KEPT, from, odds.chance(), odds.money());
            }
        }
    }

    private void setFails(UUID id, int fails) {
        pity.put(id, fails);
        store.setFails(id, fails);
    }

    // ---- reforge ----

    public Attempt reforge(Player player, String expectedRev) {
        return settled(player, reforgeChecked(player, expectedRev));
    }

    private Attempt reforgeChecked(Player player, String expectedRev) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        Attempt early = precheck(player, stack, expectedRev);
        if (early != null) {
            return early;
        }
        ForgeState state = appraise(stack);
        ForgeSettings s = settings;
        if (state.mods().isEmpty()) {
            return new Attempt(Outcome.NOTHING_TO_DO, state.level(), 100, 0);
        }
        Outcome pay = pay(player, s.reforgeCost(), null, 0);
        if (pay != null) {
            return new Attempt(pay, state.level(), 100, 0);
        }
        ForgeCategory cat = ForgeCategory.of(stack.getType());
        codec.write(stack, state.withMods(rollMods(cat, state.mods().size())));
        player.getInventory().setItemInMainHand(stack);
        store.record(player.getUniqueId(), "reforge", stack.getType().name(), state.level(), state.level(), "success", 100, s.reforgeCost());
        return new Attempt(Outcome.SUCCESS, state.level(), 100, s.reforgeCost());
    }

    // ---- sockets ----

    /** Puts the gem from the off hand into the first free socket of the item in the main hand. */
    public Attempt socket(Player player, String expectedRev) {
        return settled(player, socketChecked(player, expectedRev));
    }

    private Attempt socketChecked(Player player, String expectedRev) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        Attempt early = precheck(player, stack, expectedRev);
        if (early != null) {
            return early;
        }
        ForgeState state = appraise(stack);
        ItemStack off = player.getInventory().getItemInOffHand();
        Optional<ForgeSettings.GemDef> gem = gemOf(off);
        if (gem.isEmpty()) {
            return new Attempt(Outcome.NO_GEM, state.level(), 100, 0);
        }
        if (gem.get().category() != ForgeCategory.of(stack.getType())) {
            return new Attempt(Outcome.WRONG_GEM, state.level(), 100, 0);
        }
        int free = state.gems().indexOf("");
        if (free < 0) {
            return new Attempt(Outcome.NO_SOCKET, state.level(), 100, 0);
        }
        Outcome pay = pay(player, settings.socketCost(), null, 0);
        if (pay != null) {
            return new Attempt(pay, state.level(), 100, 0);
        }
        off.setAmount(off.getAmount() - 1);
        player.getInventory().setItemInOffHand(off.getAmount() <= 0 ? null : off);
        List<String> gems = new ArrayList<>(state.gems());
        gems.set(free, gem.get().id());
        codec.write(stack, state.withGems(gems));
        player.getInventory().setItemInMainHand(stack);
        store.record(player.getUniqueId(), "socket", stack.getType().name(), state.level(), state.level(), "success", 100, settings.socketCost());
        return new Attempt(Outcome.SUCCESS, state.level(), 100, settings.socketCost());
    }

    /** Takes the last gem out; it comes back with the configured chance, otherwise it breaks. */
    public Attempt extract(Player player, String expectedRev) {
        return settled(player, extractChecked(player, expectedRev));
    }

    private Attempt extractChecked(Player player, String expectedRev) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        Attempt early = precheck(player, stack, expectedRev);
        if (early != null) {
            return early;
        }
        ForgeState state = codec.read(stack);
        int last = -1;
        for (int i = state.gems().size() - 1; i >= 0; i--) {
            if (!state.gems().get(i).isEmpty()) {
                last = i;
                break;
            }
        }
        if (last < 0) {
            return new Attempt(Outcome.EMPTY_SOCKETS, state.level(), 100, 0);
        }
        ForgeSettings s = settings;
        Outcome pay = pay(player, s.extractCost(), null, 0);
        if (pay != null) {
            return new Attempt(pay, state.level(), s.extractKeep() * 100, 0);
        }
        ForgeSettings.GemDef gem = s.gems().get(state.gems().get(last));
        List<String> gems = new ArrayList<>(state.gems());
        gems.set(last, "");
        codec.write(stack, state.withGems(gems));
        player.getInventory().setItemInMainHand(stack);
        boolean kept = gem != null && ThreadLocalRandom.current().nextDouble() < s.extractKeep();
        if (kept) {
            give(player, gemItem(gem));
        }
        store.record(player.getUniqueId(), "extract", stack.getType().name(), state.level(), state.level(), kept ? "success" : "broken", s.extractKeep() * 100, s.extractCost());
        return new Attempt(kept ? Outcome.SUCCESS : Outcome.BROKEN, state.level(), s.extractKeep() * 100, s.extractCost());
    }

    // ---- salvage and repair ----

    public Attempt salvage(Player player, String expectedRev) {
        return settled(player, salvageChecked(player, expectedRev));
    }

    private Attempt salvageChecked(Player player, String expectedRev) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        Attempt early = precheck(player, stack, expectedRev);
        if (early != null) {
            return early;
        }
        ForgeState state = appraise(stack);
        ForgeCategory cat = ForgeCategory.of(stack.getType());
        ForgeSettings s = settings;
        double mult = 1.0 + 0.1 * state.level() + (s.quality(state.quality()).multiplier() - 1.0);
        player.getInventory().setItemInMainHand(null);
        for (ForgeSettings.SalvageOut out : s.salvage().getOrDefault(cat, List.of())) {
            int n = (int) Math.round(ThreadLocalRandom.current().nextInt(out.min(), out.max() + 1) * mult);
            if (n > 0) {
                give(player, new ItemStack(out.material(), Math.min(n, out.material().getMaxStackSize() * 4)));
            }
        }
        for (String g : state.gems()) {
            ForgeSettings.GemDef gem = g.isEmpty() ? null : s.gems().get(g);
            if (gem != null && ThreadLocalRandom.current().nextDouble() < s.extractKeep()) {
                give(player, gemItem(gem));
            }
        }
        store.record(player.getUniqueId(), "salvage", stack.getType().name(), state.level(), 0, "success", 100, 0);
        return new Attempt(Outcome.SUCCESS, 0, 100, 0);
    }

    public Attempt repair(Player player, String expectedRev) {
        return settled(player, repairChecked(player, expectedRev));
    }

    private Attempt repairChecked(Player player, String expectedRev) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        Attempt early = precheck(player, stack, expectedRev);
        if (early != null) {
            return early;
        }
        ItemMeta meta = stack.getItemMeta();
        if (!(meta instanceof Damageable d) || d.getDamage() <= 0 || stack.getType().getMaxDurability() <= 0) {
            return new Attempt(Outcome.NOTHING_TO_DO, 0, 100, 0);
        }
        int max = d.hasMaxDamage() ? d.getMaxDamage() : stack.getType().getMaxDurability();
        double percent = 100.0 * d.getDamage() / max;
        double cost = Math.ceil(percent) * settings.repairPerPercent();
        Outcome pay = pay(player, cost, null, 0);
        if (pay != null) {
            return new Attempt(pay, 0, 100, cost);
        }
        d.setDamage(0);
        stack.setItemMeta(meta);
        player.getInventory().setItemInMainHand(stack);
        store.record(player.getUniqueId(), "repair", stack.getType().name(), 0, 0, "success", 100, cost);
        return new Attempt(Outcome.SUCCESS, 0, 100, cost);
    }

    public double repairCost(ItemStack stack) {
        if (stack == null || !(stack.getItemMeta() instanceof Damageable d) || d.getDamage() <= 0 || stack.getType().getMaxDurability() <= 0) {
            return 0;
        }
        int max = d.hasMaxDamage() ? d.getMaxDamage() : stack.getType().getMaxDurability();
        return Math.ceil(100.0 * d.getDamage() / max) * settings.repairPerPercent();
    }

    // ---- shared checks and payment ----

    private Attempt precheck(Player player, ItemStack stack, String expectedRev) {
        if (!forgeable(stack)) {
            return new Attempt(Outcome.NOT_FORGEABLE, 0, 0, 0);
        }
        if (settings.requireStation() && !stationNear(player)) {
            return new Attempt(Outcome.NO_STATION, 0, 0, 0);
        }
        if (expectedRev != null && !expectedRev.equals(codec.read(stack).rev())) {
            return new Attempt(Outcome.STALE, 0, 0, 0);
        }
        return null;
    }

    public boolean stationNear(Player player) {
        Material block = Material.matchMaterial(config.getString("station.block", "SMITHING_TABLE"));
        if (block == null) {
            return true;
        }
        Location l = player.getLocation();
        int r = settings.stationRadius();
        for (int x = -r; x <= r; x++) {
            for (int y = -r / 2; y <= r / 2; y++) {
                for (int z = -r; z <= r; z++) {
                    if (l.getWorld().getBlockAt(l.getBlockX() + x, l.getBlockY() + y, l.getBlockZ() + z).getType() == block) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Makes the result of a forge action durable. The item lives in the player's own data and the money in the ledger, which cannot
     * be written in one step. The order is chosen so that a crash never costs the player: the item change and the materials are saved
     * first, the money is taken and made durable right after. A kill between the two lets one forge fee go uncollected, which is
     * a few milliseconds wide; the other order would leave a player without the item and without his money.
     */
    private Attempt settled(Player player, Attempt attempt) {
        double due = owed;
        owed = 0;
        if (!attempt.ok()) {
            return attempt;
        }
        saver.accept(player);
        if (due > 0) {
            EconomyResult r = nexus.economy().withdraw(player, due);
            if (!r.success()) {
                // the same tick checked that the player could pay, so this only happens when the economy plugin changed its mind
                plugin.getLogger().warning(player.getName() + " got a forge result but the fee of " + due + " could not be collected.");
            }
        }
        try {
            nexus.ledger().sync();
        } catch (IllegalStateException e) {
            // the item is already changed and saved: report the result, the ledger keeps retrying the fee
            plugin.getLogger().warning("Forge: the fee of " + player.getName() + " is not saved yet. " + e.getMessage());
        }
        return attempt;
    }

    private java.util.function.Consumer<Player> saver = Player::saveData;
    /** The fee of the action in progress (main thread only); taken in {@link #settled}. */
    private double owed;

    /** Replaces how player data is written; only tests need this (the mock server cannot save player data). */
    public void saver(java.util.function.Consumer<Player> saver) {
        this.saver = saver;
    }

    /** Checks that money and materials are there and takes the materials; the money is collected in {@link #settled}. Returns the failure, or null when paid. */
    private Outcome pay(Player player, double money, Material material, int count) {
        if (money > 0 && !nexus.economy().isAvailable()) {
            return Outcome.NO_ECONOMY;
        }
        if (money > 0 && !nexus.economy().has(player, money)) {
            return Outcome.NO_MONEY;
        }
        if (material != null && count > 0 && !player.getInventory().containsAtLeast(new ItemStack(material), count)) {
            return Outcome.NO_MATERIAL;
        }
        if (material != null && count > 0) {
            player.getInventory().removeItem(new ItemStack(material, count));
        }
        owed = money > 0 ? money : 0;
        return null;
    }

    private void give(Player player, ItemStack stack) {
        player.getInventory().addItem(stack).values().forEach(rest -> player.getWorld().dropItemNaturally(player.getLocation(), rest));
    }

    // ---- gems and charms ----

    public ItemStack gemItem(ForgeSettings.GemDef gem) {
        ItemStack stack = ItemBuilder.of(gem.material()).name(gem.color() + gem.name(), Placeholders.create())
                .lore(config.getStringList("gem.lore"), Placeholders.create().add("category", gem.category().name().toLowerCase(java.util.Locale.ROOT))
                        .add("amount", ItemCodec.fmt(gem.amount())).add("attribute", ItemCodec.pretty(gem.attribute())))
                .glow(true).build();
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(gemKey, PersistentDataType.STRING, gem.id());
        stack.setItemMeta(meta);
        return stack;
    }

    public Optional<ForgeSettings.GemDef> gemOf(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        String id = stack.getItemMeta().getPersistentDataContainer().get(gemKey, PersistentDataType.STRING);
        return Optional.ofNullable(id == null ? null : settings.gems().get(id));
    }

    public ItemStack charmItem() {
        ItemStack stack = ItemBuilder.of(settings.charmMaterial()).name(settings.charmName(), Placeholders.create())
                .lore(config.getStringList("protection.lore"), Placeholders.create()).glow(true).build();
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(charmKey, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public boolean isCharm(ItemStack stack) {
        return stack != null && stack.hasItemMeta() && stack.getItemMeta().getPersistentDataContainer().has(charmKey, PersistentDataType.BYTE);
    }

    private int findCharm(Player player) {
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            if (isCharm(contents[i])) {
                return i;
            }
        }
        return -1;
    }

    public int charmCount(Player player) {
        int n = 0;
        for (ItemStack s : player.getInventory().getStorageContents()) {
            if (isCharm(s)) {
                n += s.getAmount();
            }
        }
        return n;
    }
}
