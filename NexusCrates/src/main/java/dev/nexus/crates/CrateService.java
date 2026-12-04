package dev.nexus.crates;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.crates.menu.OpeningMenu;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.random.RandomGenerator;

/** Keys (items and virtual), opening crates and handing out prizes. Main thread unless noted. */
public final class CrateService {

    public static final String BYPASS_PERMISSION = "nexuscrates.bypass.permission";

    /** Outcome of an attempt to open a crate. */
    public enum OpenResult { STARTED, PENDING, NO_KEY, NO_PERMISSION, NO_REWARDS, INVENTORY_FULL, BUSY, LOADING }

    private final NexusCrates plugin;
    private final NexusAPI nexus;
    private final KeyRepository repo;
    private final OpeningLog log;
    private final NamespacedKey keyTag;
    private final Map<UUID, Map<String, Integer>> virtualKeys = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> busy = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private RandomGenerator random = RandomGenerator.getDefault();

    public CrateService(NexusCrates plugin, NexusAPI nexus, KeyRepository repo, OpeningLog log) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repo = repo;
        this.log = log;
        this.keyTag = new NamespacedKey(plugin, "crate_key");
    }

    void setRandom(RandomGenerator random) {
        this.random = random;
    }

    public OpeningLog log() {
        return log;
    }

    // ---------------------------------------------------------------- virtual keys

    public void load(UUID uuid) {
        repo.load(uuid).thenAccept(map -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (plugin.getServer().getPlayer(uuid) != null) {
                virtualKeys.put(uuid, new java.util.concurrent.ConcurrentHashMap<>(map));
            }
        }));
    }

    public void forget(UUID uuid) {
        virtualKeys.remove(uuid);
        busy.remove(uuid);
    }

    public boolean loaded(UUID uuid) {
        return virtualKeys.containsKey(uuid);
    }

    /** Cached virtual keys of an online player (0 while loading). */
    public int virtualKeys(UUID uuid, String crate) {
        Map<String, Integer> map = virtualKeys.get(uuid);
        return map == null ? 0 : map.getOrDefault(crate, 0);
    }

    /** Looks up virtual keys from the database (for offline players). */
    public CompletableFuture<Map<String, Integer>> lookupKeys(UUID uuid) {
        return repo.load(uuid);
    }

    /** Adds (or with a negative amount, takes up to) virtual keys. Completes on the main thread with the new amount. */
    public CompletableFuture<Integer> giveVirtual(UUID uuid, String crate, int amount) {
        CompletableFuture<Integer> result = new CompletableFuture<>();
        CompletableFuture<Integer> db = amount >= 0 ? repo.add(uuid, crate, amount) : repo.take(uuid, crate, -amount);
        db.whenComplete((n, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Could not change crate keys for " + uuid + ": " + err.getMessage());
                result.completeExceptionally(err);
                return;
            }
            if (n >= 0) {
                Map<String, Integer> map = virtualKeys.get(uuid);
                if (map != null) {
                    map.put(crate, n);
                }
            }
            result.complete(n);
        }));
        return result;
    }

    // ---------------------------------------------------------------- key items

    public ItemStack keyItem(Crate crate, int amount) {
        ItemStack item = ItemParser.parse(crate.keySection(), Placeholders.create().parsed("crate", crate.displayName()));
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(keyTag, PersistentDataType.STRING, crate.id());
        item.setItemMeta(meta);
        item.setAmount(Math.max(1, Math.min(amount, item.getMaxStackSize())));
        return item;
    }

    /** The crate id a key item opens, or null if the item isn't a Nexus crate key. */
    public String keyCrate(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer().get(keyTag, PersistentDataType.STRING);
    }

    /** Gives key items; any that don't fit are dropped at the player's feet. */
    public void givePhysical(Player player, Crate crate, int amount) {
        ItemStack key = keyItem(crate, 1);
        int left = InventoryUtil.give(player.getInventory(), key, amount);
        while (left > 0) {
            int n = Math.min(left, key.getMaxStackSize());
            player.getWorld().dropItemNaturally(player.getLocation(), key.asQuantity(n));
            left -= n;
        }
    }

    /** Last counted key items per player and crate, for placeholder requests from other threads. */
    private final Map<String, Integer> physicalKeyCache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Key items in the player's inventory. Inventories may only be read on the main thread; requests from other
     * threads (PlaceholderAPI) get the last count made on the main thread (Stage 5).
     */
    public int physicalKeys(Player player, Crate crate) {
        String key = player.getUniqueId() + ":" + crate.id();
        if (!org.bukkit.Bukkit.isPrimaryThread()) {
            return physicalKeyCache.getOrDefault(key, 0);
        }
        int count = InventoryUtil.count(player.getInventory(), s -> crate.id().equals(keyCrate(s)));
        physicalKeyCache.put(key, count);
        return count;
    }

    /** Forgets cached counts of a player who left. */
    public void forgetKeys(UUID uuid) {
        String prefix = uuid + ":";
        physicalKeyCache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    // ---------------------------------------------------------------- opening

    public boolean isOpening(UUID uuid) {
        return busy.contains(uuid);
    }

    /**
     * Opens a crate with one of the player's keys: a key item in hand or inventory first (if the crate takes them),
     * then a virtual key. {@code from} is the crate block, or null when opened from the menu / a command.
     */
    public OpenResult open(Player player, Crate crate, Location from) {
        UUID id = player.getUniqueId();
        if (busy.contains(id)) {
            return OpenResult.BUSY;
        }
        if (!crate.permission().isEmpty() && !nexus.permissions().has(player, crate.permission())
                && !nexus.permissions().has(player, BYPASS_PERMISSION)) {
            return OpenResult.NO_PERMISSION;
        }
        if (crate.totalWeight() <= 0) {
            return OpenResult.NO_REWARDS;
        }
        CrateReward reward = crate.pick(random);
        if (plugin.settingsFile().getBoolean("opening.require-inventory-space", true) && !reward.rewards().fits(player)) {
            return OpenResult.INVENTORY_FULL;
        }
        if (crate.keyMode().physical()) {
            ItemStack hand = player.getInventory().getItemInMainHand();
            boolean taken = false;
            if (crate.id().equals(keyCrate(hand))) {
                hand.setAmount(hand.getAmount() - 1);
                player.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
                taken = true;
            } else if (plugin.settingsFile().getBoolean("keys.use-keys-from-inventory", true)) {
                taken = InventoryUtil.remove(player.getInventory(), s -> crate.id().equals(keyCrate(s)), 1);
            }
            if (taken) {
                start(player, crate, reward, "physical");
                return OpenResult.STARTED;
            }
        }
        if (crate.keyMode().virtual()) {
            if (!loaded(id)) {
                return OpenResult.LOADING;
            }
            if (virtualKeys(id, crate.id()) > 0) {
                busy.add(id);
                giveVirtual(id, crate.id(), -1).whenComplete((n, err) -> {
                    busy.remove(id);
                    Player online = plugin.getServer().getPlayer(id);
                    if (online == null) {
                        if (err == null && n >= 0) {
                            repo.add(id, crate.id(), 1); // refund: they left before it opened
                        }
                        return;
                    }
                    if (err != null || n < 0) {
                        report(online, crate, OpenResult.NO_KEY, from);
                        return;
                    }
                    start(online, crate, reward, "virtual");
                });
                return OpenResult.PENDING;
            }
        }
        return OpenResult.NO_KEY;
    }

    /** Tells the player why a crate didn't open; pushes them back from the block when they had no key. */
    public void report(Player player, Crate crate, OpenResult result, Location from) {
        Placeholders ph = placeholders(crate);
        switch (result) {
            case NO_KEY -> {
                plugin.messages().send(player, "open.no-key", ph);
                double push = plugin.settingsFile().getDouble("opening.knockback", 0.8);
                if (from != null && push > 0) {
                    Vector away = player.getLocation().toVector().subtract(from.clone().add(0.5, 0, 0.5).toVector());
                    away.setY(0);
                    if (away.lengthSquared() > 0.0001) {
                        player.setVelocity(away.normalize().multiply(push).setY(0.3));
                    }
                }
            }
            case NO_PERMISSION -> plugin.messages().send(player, "open.no-permission", ph);
            case NO_REWARDS -> plugin.messages().send(player, "open.no-rewards", ph);
            case INVENTORY_FULL -> plugin.messages().send(player, "open.inventory-full", ph);
            case BUSY -> plugin.messages().send(player, "open.busy", ph);
            case LOADING -> plugin.messages().send(player, "open.loading", ph);
            default -> {
                return;
            }
        }
        nexus.sounds().play(player, plugin.settingsFile().getString("sounds.error", "error"));
    }

    private void start(Player player, Crate crate, CrateReward reward, String keyType) {
        Opening opening = new Opening(crate, reward);
        // Written before the animation: if the server stops hard before the prize is given, the next join delivers it.
        opening.written = log.insert(new OpeningLog.Entry(opening.id(), player.getUniqueId(), player.getName(), crate.id(),
                reward.id(), reward.name(), keyType, System.currentTimeMillis(), OpeningLog.PENDING));
        opening.written.exceptionally(e -> warn("log a crate opening", e));
        nexus.sounds().play(player, plugin.settingsFile().getString("sounds.open", "click"));
        boolean instant = crate.animation() == Animation.INSTANT
                || (player.isSneaking() && plugin.settingsFile().getBoolean("opening.sneak-to-skip", true));
        if (instant) {
            finish(player, opening);
            return;
        }
        busy.add(player.getUniqueId());
        new OpeningMenu(plugin, opening, player).open(player);
    }

    /** Gives the prize of an opening, once. Called by the animation (or straight away for instant crates). */
    public void finish(Player player, Opening opening) {
        busy.remove(player.getUniqueId());
        if (!opening.markGiven()) {
            return;
        }
        give(player, opening.crate(), opening.reward());
        // Only after the PENDING row is written (MySQL runs queries on several threads).
        opening.written.thenCompose(v -> log.settle(opening.id(), OpeningLog.GIVEN))
                .exceptionally(e -> warn("log a crate prize", e));
    }

    private void give(Player player, Crate crate, CrateReward reward) {
        Placeholders ph = placeholders(crate).parsed("reward", reward.name())
                .parsed("rarity", rarity(reward.rarity())).add("chance", formatChance(crate.chance(reward)));
        reward.rewards().give(nexus, player, RewardBundle.Overflow.DROP, ph);
        plugin.messages().send(player, "open.won", ph);
        nexus.sounds().play(player, plugin.settingsFile().getString("sounds.win", "success"));
        if (reward.broadcast()) {
            plugin.messages().broadcast("open.broadcast", ph.add("player", player.getName()));
        }        plugin.getServer().getPluginManager().callEvent(
                new dev.nexus.crates.event.CrateWinEvent(player, crate, reward, crate.chance(reward)));
    }

    /**
     * Delivers openings that were interrupted (server crash during an animation). Only rows older than
     * {@code opening.recover-after-seconds} are taken, so an opening still running on another server isn't.
     */
    public void recover(Player player) {
        long age = Math.max(5, plugin.settingsFile().getLong("opening.recover-after-seconds", 30)) * 1000L;
        UUID uuid = player.getUniqueId();
        log.pending(uuid, System.currentTimeMillis() - age).thenAccept(rows -> {
            for (OpeningLog.Entry row : rows) {
                Crate crate = plugin.catalog().get(row.crate());
                CrateReward reward = crate == null ? null : crate.reward(row.reward());
                log.settle(row.id(), reward == null ? OpeningLog.MISSING : OpeningLog.GIVEN).thenAccept(won -> {
                    if (!won) {
                        return; // delivered elsewhere meanwhile
                    }
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        Player online = plugin.getServer().getPlayer(uuid);
                        if (reward == null) {
                            plugin.getLogger().warning("An interrupted opening of " + row.playerName() + " (" + row.crate() + " / "
                                    + row.reward() + ") can't be delivered: that crate or prize no longer exists.");
                            return;
                        }
                        if (online == null) {
                            log.reopen(row.id()).exceptionally(e -> warn("keep a crate prize pending", e)); // left again
                            return;
                        }
                        plugin.messages().send(online, "open.recovered", placeholders(crate).parsed("reward", reward.name()));
                        give(online, crate, reward);
                    });
                });
            }
        }).exceptionally(e -> warn("read interrupted crate openings", e));
    }

    private <T> T warn(String what, Throwable e) {
        plugin.getLogger().warning("Could not " + what + ": " + e.getMessage());
        return null;
    }

    public String rarity(String id) {
        return plugin.settingsFile().getString("rarities." + id, id);
    }

    public String formatChance(double percent) {
        if (percent >= 10) {
            return String.format(java.util.Locale.ROOT, "%.1f%%", percent);
        }
        return String.format(java.util.Locale.ROOT, "%.2f%%", percent);
    }

    public Placeholders placeholders(Crate crate) {
        return Placeholders.create().add("crate_id", crate.id()).parsed("crate", crate.displayName());
    }
}
