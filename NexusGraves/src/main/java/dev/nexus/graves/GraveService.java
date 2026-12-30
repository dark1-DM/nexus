package dev.nexus.graves;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Keeps the active graves. Everything here runs on the main thread. A grave row is written before a death hands over its drops and
 * before any item leaves a grave, so a crash can lose nothing that was inside a grave and cannot hand the same item out twice
 * (the row always says what is still inside).
 */
public final class GraveService {

    public enum Access { OWNER, KILLER, PUBLIC, ADMIN, DENIED }

    public enum TakeResult { OK, PARTIAL, NOTHING_FIT, GONE }

    private final Plugin plugin;
    private final GraveStore store;
    private final MessageBundle messages;
    private final LongSupplier clock;
    private volatile GraveSettings settings;
    private final Map<String, Grave> byRef = new LinkedHashMap<>();
    private final Map<String, String> byBlock = new HashMap<>();
    private final Map<String, UUID> labels = new HashMap<>();
    private final Set<String> publicShown = new java.util.HashSet<>();

    public GraveService(Plugin plugin, GraveStore store, MessageBundle messages, GraveSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.store = store;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
    }

    public GraveSettings settings() {
        return settings;
    }

    public void update(GraveSettings s) {
        this.settings = s;
    }

    public long now() {
        return clock.getAsLong();
    }

    // ---- loading ----

    /** Loads the stored graves and puts the blocks back where the world lost them. Returns how many were loaded. */
    public int load() throws SQLException {
        byRef.clear();
        byBlock.clear();
        for (Grave g : store.loadAll()) {
            byRef.put(g.ref(), g);
            byBlock.put(g.blockKey(), g.ref());
        }
        for (Grave g : byRef.values()) {
            World w = plugin.getServer().getWorld(g.worldName());
            if (w != null && w.isChunkLoaded(g.x() >> 4, g.z() >> 4)) {
                restore(g, w);
            }
        }
        return byRef.size();
    }

    public void onChunkLoad(Chunk chunk) {
        if (byRef.isEmpty()) {
            return;
        }
        String world = chunk.getWorld().getName();
        for (Grave g : byRef.values()) {
            if (g.worldName().equals(world) && (g.x() >> 4) == chunk.getX() && (g.z() >> 4) == chunk.getZ()) {
                restore(g, chunk.getWorld());
            }
        }
    }

    private void restore(Grave g, World w) {
        Block b = w.getBlockAt(g.x(), g.y(), g.z());
        if (b.getType() != settings.marker() && (b.getType().isAir() || (b.isReplaceable() && !b.isLiquid()))) {
            b.setType(settings.marker(), false);
        }
        label(g, w);
    }

    // ---- reading ----

    public Optional<Grave> byRef(String ref) {
        return Optional.ofNullable(byRef.get(ref));
    }

    public Optional<Grave> at(Block block) {
        String ref = byBlock.get(Grave.blockKey(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
        return ref == null ? Optional.empty() : Optional.ofNullable(byRef.get(ref));
    }

    public List<Grave> of(UUID owner) {
        List<Grave> out = new ArrayList<>();
        for (Grave g : byRef.values()) {
            if (g.owner().equals(owner)) {
                out.add(g);
            }
        }
        return out;
    }

    public List<Grave> all() {
        return new ArrayList<>(byRef.values());
    }

    public int count(UUID owner) {
        int n = 0;
        for (Grave g : byRef.values()) {
            if (g.owner().equals(owner)) {
                n++;
            }
        }
        return n;
    }

    public Access access(Player p, Grave g) {
        if (p.hasPermission("nexusgraves.admin.others")) {
            return Access.ADMIN;
        }
        if (p.getUniqueId().equals(g.owner())) {
            return Access.OWNER;
        }
        long now = now();
        if (now >= g.ownerUntil()) {
            return p.hasPermission("nexusgraves.loot") ? Access.PUBLIC : Access.DENIED;
        }
        if (settings.killerAccess() && g.killer() != null && g.killer().equals(p.getUniqueId()) && p.hasPermission("nexusgraves.loot")) {
            return Access.KILLER;
        }
        return Access.DENIED;
    }

    // ---- creating ----

    /**
     * Turns a death into a grave. Returns empty, and the caller must leave the drops alone, when no grave could be made
     * (no place found, the event was cancelled, or the row could not be written).
     */
    public Optional<Grave> create(Player victim, List<ItemStack> drops, int xp, UUID killer, Location death) {
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack i : drops) {
            if (i != null && !i.getType().isAir() && i.getAmount() > 0) {
                items.add(i.clone());
            }
        }
        if (items.isEmpty() && xp <= 0) {
            return Optional.empty();
        }
        GraveCreateEvent event = new GraveCreateEvent(victim, death, items);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled() || (items.isEmpty() && xp <= 0)) {
            return Optional.empty();
        }
        Block spot = findSpot(death);
        if (spot == null) {
            return Optional.empty();
        }
        long now = now();
        String ref = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Grave g = new Grave(ref, victim.getUniqueId(), victim.getName(), killer, spot.getWorld().getName(), spot.getX(), spot.getY(), spot.getZ(), Math.max(0, xp), items,
                now, now + settings.ownerOnlySeconds() * 1000L, now + settings.expireSeconds() * 1000L);
        try {
            store.insert(g);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not store the grave of " + victim.getName() + "; the items drop as usual.", e);
            return Optional.empty();
        }
        byRef.put(ref, g);
        byBlock.put(g.blockKey(), ref);
        spot.setType(settings.marker(), false);
        label(g, spot.getWorld());
        trim(victim.getUniqueId(), ref);
        return Optional.of(g);
    }

    /** Over the limit: the oldest grave of the owner gives way (its items drop at its place, as on expiry). */
    private void trim(UUID owner, String keep) {
        List<Grave> mine = of(owner);
        while (mine.size() > settings.maxGraves()) {
            Grave oldest = mine.get(0);
            if (oldest.ref().equals(keep)) {
                break;
            }
            mine.remove(0);
            close(oldest, true);
        }
    }

    Block findSpot(Location death) {
        World w = death.getWorld();
        if (w == null) {
            return null;
        }
        int bx = death.getBlockX();
        int bz = death.getBlockZ();
        int by = Math.max(w.getMinHeight() + 1, Math.min(w.getMaxHeight() - 2, death.getBlockY()));
        Block found = search(w, bx, by, bz);
        if (found != null) {
            return found;
        }
        Location spawn = w.getSpawnLocation();
        int sy = w.getHighestBlockYAt(spawn.getBlockX(), spawn.getBlockZ()) + 1;
        return search(w, spawn.getBlockX(), sy, spawn.getBlockZ());
    }

    private Block search(World w, int bx, int by, int bz) {
        int radius = settings.searchRadius();
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    for (int k = 0; k <= 6; k++) {
                        for (int sign = 1; sign >= -1; sign -= 2) {
                            int dy = k * sign;
                            if (k == 0 && sign == -1) {
                                continue;
                            }
                            int y = by + dy;
                            if (y <= w.getMinHeight() || y >= w.getMaxHeight() - 1) {
                                continue;
                            }
                            Block b = w.getBlockAt(bx + dx, y, bz + dz);
                            if (usable(b)) {
                                return b;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private boolean usable(Block b) {
        if (!(b.getType().isAir() || b.isReplaceable()) || b.isLiquid()) {
            return false;
        }
        if (byBlock.containsKey(Grave.blockKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()))) {
            return false;
        }
        if (!b.getWorld().getWorldBorder().isInside(b.getLocation())) {
            return false;
        }
        Block below = b.getRelative(0, -1, 0);
        return below.getType().isSolid() && !below.isLiquid() && !below.getType().name().contains("MAGMA") && !below.getType().name().contains("CACTUS");
    }

    // ---- taking and closing ----

    /** Hands out what fits; the row is rewritten first, then the items are given. */
    public TakeResult take(Player p, Grave g) {
        if (!byRef.containsKey(g.ref())) {
            return TakeResult.GONE;
        }
        List<ItemStack> remaining = new ArrayList<>();
        List<ItemStack> give = new ArrayList<>();
        var probe = plugin.getServer().createInventory(null, 36);
        ItemStack[] held = p.getInventory().getStorageContents();
        for (int i = 0; i < held.length; i++) {
            held[i] = held[i] == null ? null : held[i].clone();
        }
        probe.setContents(held);
        for (ItemStack stack : g.items()) {
            Map<Integer, ItemStack> left = probe.addItem(stack.clone());
            if (left.isEmpty()) {
                give.add(stack.clone());
            } else {
                ItemStack rest = left.values().iterator().next();
                int fit = stack.getAmount() - rest.getAmount();
                if (fit > 0) {
                    ItemStack part = stack.clone();
                    part.setAmount(fit);
                    give.add(part);
                    ItemStack other = stack.clone();
                    other.setAmount(rest.getAmount());
                    remaining.add(other);
                } else {
                    remaining.add(stack.clone());
                }
            }
        }
        int xp = g.xp();
        if (give.isEmpty() && xp <= 0) {
            return TakeResult.NOTHING_FIT;
        }
        boolean empty = remaining.isEmpty();
        try {
            if (empty ? !store.delete(g.ref()) : !store.updateContents(g.ref(), remaining, 0)) {
                forget(g);
                return TakeResult.GONE;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not update grave " + g.ref() + "; nothing was handed out.", e);
            return TakeResult.NOTHING_FIT;
        }
        g.contents(remaining, 0);
        for (ItemStack s : give) {
            p.getInventory().addItem(s);
        }
        if (xp > 0) {
            p.giveExp(xp);
        }
        if (empty) {
            forget(g);
            return TakeResult.OK;
        }
        return TakeResult.PARTIAL;
    }

    /** Removes a grave; what is left in it drops at its place or is discarded, as configured. Returns false when it was already gone. */
    public boolean close(Grave g, boolean dropContents) {
        if (!byRef.containsKey(g.ref())) {
            return false;
        }
        try {
            if (!store.delete(g.ref())) {
                forget(g);
                return false;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not remove grave " + g.ref(), e);
            return false;
        }
        List<ItemStack> left = new ArrayList<>(g.items());
        int xp = g.xp();
        g.contents(List.of(), 0);
        World w = plugin.getServer().getWorld(g.worldName());
        forget(g);
        if (dropContents && w != null) {
            Location at = new Location(w, g.x() + 0.5, g.y() + 0.5, g.z() + 0.5);
            for (ItemStack i : left) {
                w.dropItemNaturally(at, i);
            }
            if (xp > 0) {
                w.spawn(at, org.bukkit.entity.ExperienceOrb.class, orb -> orb.setExperience(xp));
            }
        }
        return true;
    }

    /** Takes the grave out of memory and removes its block and label. */
    private void forget(Grave g) {
        byRef.remove(g.ref());
        byBlock.remove(g.blockKey());
        publicShown.remove(g.ref());
        World w = plugin.getServer().getWorld(g.worldName());
        if (w != null) {
            Block b = w.getBlockAt(g.x(), g.y(), g.z());
            if (b.getType() == settings.marker()) {
                b.setType(Material.AIR, false);
            }
        }
        UUID label = labels.remove(g.ref());
        if (label != null) {
            Entity e = plugin.getServer().getEntity(label);
            if (e != null) {
                e.remove();
            }
        }
    }

    /** Expires graves whose time is up and flips labels when the owner window ends. Called once a second. */
    public int tick() {
        long now = now();
        int expired = 0;
        for (Grave g : new ArrayList<>(byRef.values())) {
            if (now >= g.expiresAt()) {
                if (close(g, settings.dropOnExpire())) {
                    expired++;
                    Player owner = plugin.getServer().getPlayer(g.owner());
                    if (owner != null) {
                        messages.send(owner, "info.expired", Placeholders.of("x", g.x(), "y", g.y(), "z", g.z()));
                    }
                }
            } else if (now >= g.ownerUntil() && publicShown.add(g.ref())) {
                World w = plugin.getServer().getWorld(g.worldName());
                if (w != null) {
                    label(g, w);
                }
                Player owner = plugin.getServer().getPlayer(g.owner());
                if (owner != null) {
                    messages.send(owner, "info.public", Placeholders.of("x", g.x(), "y", g.y(), "z", g.z()));
                }
            }
        }
        return expired;
    }

    // ---- label ----

    private void label(Grave g, World w) {
        if (!settings.label() || !w.isChunkLoaded(g.x() >> 4, g.z() >> 4)) {
            return;
        }
        UUID old = labels.get(g.ref());
        if (old != null) {
            Entity e = plugin.getServer().getEntity(old);
            if (e != null) {
                e.remove();
            }
        }
        boolean open = now() >= g.ownerUntil();
        Location at = new Location(w, g.x() + 0.5, g.y() + 1.15, g.z() + 0.5);
        TextDisplay d = w.spawn(at, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.setBillboard(Display.Billboard.CENTER);
            t.setSeeThrough(false);
            t.text(messages.get(open ? "label.public" : "label.owner", Placeholders.of("player", g.ownerName())));
        });
        labels.put(g.ref(), d.getUniqueId());
    }

    /** Removes the labels before the plugin goes (they are not saved, but a reload would double them). */
    public void shutdown() {
        for (UUID id : labels.values()) {
            Entity e = plugin.getServer().getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        labels.clear();
    }

    public boolean isMarker(Block b) {
        return at(b).isPresent();
    }
}
