package dev.nexus.vaults;

import dev.nexus.core.util.ItemSerializer;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

/** Opens, saves and closes vault pages. Main thread only. */
final class VaultService {

    static final long LEASE_MILLIS = 120_000L;

    private final NexusVaults plugin;
    private final VaultStore store;
    /** Tells this run of this server apart from every other one holding leases. */
    private final String holder = UUID.randomUUID().toString();
    private final Map<String, Vault> open = new HashMap<>();
    private boolean stopping;

    VaultService(NexusVaults plugin, VaultStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    VaultStore store() {
        return store;
    }

    Vault session(String owner, int page) {
        return open.get(owner + "#" + page);
    }

    static UUID lane(String owner) {
        return UUID.fromString(owner.substring(owner.indexOf(':') + 1));
    }

    /** Shows a page to the player, unless someone else has it open. The rights are asked again at every click. */
    void open(Player player, String owner, int page, Component title, BooleanSupplier canPut, BooleanSupplier canTake) {
        if (stopping) {
            return;
        }
        if (plugin.settings().getStringList("disabled-worlds").contains(player.getWorld().getName())
                && !player.hasPermission("nexusvaults.admin")) {
            plugin.messages().send(player, "error.world");
            return;
        }
        String key = owner + "#" + page;
        Vault vault = open.get(key);
        if (vault != null) {
            // still loading, being written back, or looked at by somebody else
            if (!vault.loaded || !player.getUniqueId().equals(vault.viewer)) {
                plugin.messages().send(player, "error.in-use");
            }
            return;
        }
        Vault fresh = new Vault(owner, page, lane(owner));
        fresh.viewer = player.getUniqueId();
        open.put(key, fresh);
        long now = System.currentTimeMillis();
        store.acquire(fresh.lane, owner, page, holder, now, now + LEASE_MILLIS).whenComplete((data, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> loaded(player, fresh, title, canPut, canTake, data, error)));
    }

    private void loaded(Player player, Vault vault, Component title, BooleanSupplier canPut, BooleanSupplier canTake, String data, Throwable error) {
        String key = vault.owner + "#" + vault.page;
        if (open.get(key) != vault) {
            // dropped while loading (the guild went away, or shutdown)
            if (data != null && !stopping) {
                store.write(vault.lane, vault.owner, vault.page, data, holder, 0, true);
            }
            return;
        }
        if (error != null || data == null) {
            open.remove(key);
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Could not load vault " + key, error);
            }
            plugin.messages().send(player, error != null ? "error.failed" : "error.in-use");
            return;
        }
        Map<Integer, ItemStack> items = decode(data);
        if (items == null) {
            open.remove(key);
            // give the lease back without touching what is stored
            store.write(vault.lane, vault.owner, vault.page, data, holder, 0, true);
            plugin.getLogger().severe("Vault " + key + " holds an item this server can't read; it stays closed and unchanged.");
            plugin.messages().send(player, "error.broken");
            return;
        }
        int rows = Math.max(1, Math.min(6, plugin.settings().getInt("rows", 6)));
        for (int slot : items.keySet()) {
            rows = Math.max(rows, Math.min(6, slot / 9 + 1));
        }
        vault.inventory = plugin.getServer().createInventory(vault, rows * 9, title);
        items.forEach(vault.inventory::setItem);
        vault.counts = counts(vault);
        vault.loaded = true;
        vault.viewer = null;
        if (player.isOnline() && !player.isDead()) {
            show(player, vault, canPut, canTake);
        } else {
            save(vault);
        }
    }

    private void show(Player player, Vault vault, BooleanSupplier canPut, BooleanSupplier canTake) {
        player.closeInventory(); // closing another page saves it before this one is claimed
        vault.viewer = player.getUniqueId();
        vault.viewerName = player.getName();
        vault.canPut = canPut;
        vault.canTake = canTake;
        player.openInventory(vault.inventory);
    }

    /** Saves once on the next tick, after the click has moved the items. */
    void changed(Vault vault) {
        if (!vault.saveScheduled && !stopping) {
            vault.saveScheduled = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                vault.saveScheduled = false;
                // once closed, closed() has already written it and given the lease back
                if (vault.viewer != null && open.get(vault.owner + "#" + vault.page) == vault) {
                    save(vault);
                }
            });
        }
    }

    void closed(Vault vault, Player player) {
        if (!stopping && player.getUniqueId().equals(vault.viewer)) {
            record(vault);
            vault.viewer = null;
            save(vault); // nobody is looking any more: gives the lease back
        }
    }

    /** Every few seconds: keeps the leases of open vaults alive and retries failed writes. */
    void tick() {
        for (Vault vault : new ArrayList<>(open.values())) {
            if (vault.loaded && (vault.viewer != null || vault.failed)) {
                save(vault);
            }
        }
    }

    private void save(Vault vault) {
        String data = encode(vault);
        record(vault);
        boolean release = vault.viewer == null;
        int number = ++vault.writesStarted;
        String key = vault.owner + "#" + vault.page;
        vault.writes = vault.writes.handle((a, b) -> null)
                .thenCompose(x -> store.write(vault.lane, vault.owner, vault.page, data, holder, System.currentTimeMillis() + LEASE_MILLIS, release))
                .handle((rows, error) -> {
                    if (plugin.isEnabled()) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> written(vault, key, number, release, data, rows, error));
                    }
                    return null;
                });
    }

    private void written(Vault vault, String key, int number, boolean release, String data, Integer rows, Throwable error) {
        if (open.get(key) != vault) {
            return;
        }
        if (error != null) {
            // the session stays, with its items; the next tick tries again
            vault.failed = true;
            plugin.getLogger().log(Level.WARNING, "Could not save vault " + key + ", trying again", error);
            return;
        }
        if (rows == 0) {
            open.remove(key);
            plugin.getLogger().severe("The lease of vault " + key + " was lost; this was not saved: " + data.replace('\n', ' '));
            Player viewer = vault.viewer == null ? null : plugin.getServer().getPlayer(vault.viewer);
            vault.viewer = null;
            if (viewer != null) {
                viewer.closeInventory();
                plugin.messages().send(viewer, "error.failed");
            }
            return;
        }
        vault.failed = false;
        if (release && number == vault.writesStarted && vault.viewer == null) {
            open.remove(key);
        }
    }

    /** Writes what moved since the last save: guild vaults to their log, other people's vaults to the audit log. */
    private void record(Vault vault) {
        Map<String, Integer> now = counts(vault);
        Map<String, Integer> before = vault.counts;
        vault.counts = now;
        boolean guild = vault.owner.startsWith("g:");
        if (vault.viewer == null || !guild && vault.owner.endsWith(vault.viewer.toString())) {
            return;
        }
        Map<String, Integer> moved = new HashMap<>(now);
        before.forEach((item, amount) -> moved.merge(item, -amount, Integer::sum));
        moved.forEach((item, amount) -> {
            if (amount == 0) {
                return;
            }
            ItemStack stack = ItemSerializer.fromBase64(item);
            String name = stack == null ? "?" : stack.getType().name();
            String action = amount > 0 ? "PUT" : "TAKE";
            if (guild) {
                store.log(vault.lane, vault.owner, new VaultStore.Move(System.currentTimeMillis(), vault.viewerName, action, Math.abs(amount), name));
            }
            Player viewer = vault.viewer == null ? null : plugin.getServer().getPlayer(vault.viewer);
            if (viewer != null && viewer.hasPermission("nexusvaults.admin") && (!guild || !plugin.memberOf(viewer, vault.owner))) {
                plugin.nexus().audit().record(viewer, plugin, "vault.edit", vault.owner + " page " + vault.page, action + " " + Math.abs(amount) + "x " + name);
            }
        });
    }

    private static Map<String, Integer> counts(Vault vault) {
        Map<String, Integer> out = new HashMap<>();
        for (ItemStack item : vault.inventory.getContents()) {
            if (item != null && item.getType() != Material.AIR) {
                out.merge(ItemSerializer.toBase64(item.asOne()), item.getAmount(), Integer::sum);
            }
        }
        return out;
    }

    static String encode(Vault vault) {
        StringBuilder out = new StringBuilder();
        for (int slot = 0; slot < vault.inventory.getSize(); slot++) {
            ItemStack item = vault.inventory.getItem(slot);
            if (item != null && item.getType() != Material.AIR) {
                out.append(slot).append(':').append(ItemSerializer.toBase64(item)).append('\n');
            }
        }
        return out.toString();
    }

    /** Slot to item, or null when anything in it can't be read (so it is never written over). */
    static Map<Integer, ItemStack> decode(String data) {
        Map<Integer, ItemStack> out = new HashMap<>();
        for (String line : data.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            int colon = line.indexOf(':');
            ItemStack item = colon < 1 ? null : ItemSerializer.fromBase64(line.substring(colon + 1));
            if (item == null) {
                return null;
            }
            try {
                out.put(Integer.parseInt(line.substring(0, colon)), item);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    /** Closes an owner's vaults for one viewer (they left the guild). */
    void close(String owner, UUID viewer) {
        for (Vault vault : new ArrayList<>(open.values())) {
            if (vault.owner.equals(owner) && viewer.equals(vault.viewer)) {
                Player p = plugin.getServer().getPlayer(viewer);
                if (p != null) {
                    p.closeInventory();
                }
            }
        }
    }

    /**
     * Closes and lets go of every vault of an owner that is going away. The returned future completes when all of
     * their writes are stored, so the pages can then be moved.
     */
    CompletableFuture<Void> retire(String owner) {
        List<CompletableFuture<Void>> writes = new ArrayList<>();
        for (Vault vault : new ArrayList<>(open.values())) {
            if (vault.owner.equals(owner)) {
                if (vault.viewer != null && vault.loaded) {
                    Player p = plugin.getServer().getPlayer(vault.viewer);
                    if (p != null) {
                        p.closeInventory();
                    }
                }
                open.remove(owner + "#" + vault.page);
                writes.add(vault.writes);
            }
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new));
    }

    /** Saves everything and waits for it. */
    void shutdown() {
        stopping = true;
        List<Vault> all = new ArrayList<>(open.values());
        open.clear();
        for (Vault vault : all) {
            if (!vault.loaded) {
                continue;
            }
            record(vault);
            try {
                store.writeNow(vault.lane, vault.owner, vault.page, encode(vault), holder);
            } catch (java.sql.SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not save vault " + vault.owner + "#" + vault.page + ": " + encode(vault).replace('\n', ' '), e);
            }
            Player p = vault.viewer == null ? null : plugin.getServer().getPlayer(vault.viewer);
            if (p != null) {
                p.closeInventory();
            }
        }
    }

}
