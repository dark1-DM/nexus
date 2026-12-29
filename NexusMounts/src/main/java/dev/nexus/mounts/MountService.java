package dev.nexus.mounts;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Mounts are rows in the database first; the horse is only there while it is out. One mount per player is out at a time. The
 * entity is never persistent, carries a marker, and is removed on quit, on death, on a crash cleanup and when the plugin stops.
 */
public final class MountService {

    public enum Result { OK, NOT_LOADED, NOT_YOURS, DOWNED, COMBAT, REGION, CAP, WORLD, ERROR }

    public enum GiveResult { OK, GARAGE_FULL, UNKNOWN_KIND, NOT_LOADED }

    public enum Stat { SPEED, JUMP, HEALTH }

    public enum UpgradeResult { OK, MAXED, NO_MONEY, ERROR }

    public enum LockResult { OK, ALREADY, NOT_HORSE, NOT_TAMED, DISABLED }

    public static final class Account {
        final List<MountData> mounts = new ArrayList<>();
        long outId;
        boolean loaded;
        int stamina = Integer.MAX_VALUE;
        long dashAt;

        public boolean loaded() {
            return loaded;
        }
    }

    public record Out(MountData mount, AbstractHorse entity, UUID owner) {
    }

    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N} '_-]+");

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MountStore store;
    private final MessageBundle messages;
    private volatile Map<String, MountKind> kinds;
    private volatile MountSettings settings;
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, Out> out = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> locks = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> trust = new ConcurrentHashMap<>();
    private final NamespacedKey markKey;
    private MountHooks hooks = new MountHooks(null);
    private long summoned;
    private long downs;

    public MountService(Plugin plugin, NexusAPI nexus, MountStore store, Map<String, MountKind> kinds, MountSettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.kinds = kinds;
        this.settings = settings;
        this.messages = messages;
        this.markKey = new NamespacedKey(plugin, "mount");
    }

    public void update(Map<String, MountKind> kinds, MountSettings settings) {
        this.kinds = kinds;
        this.settings = settings;
    }

    public void hooks(MountHooks hooks) {
        this.hooks = hooks;
    }

    public MountSettings settings() {
        return settings;
    }

    public Map<String, MountKind> kinds() {
        return kinds;
    }

    public MountKind kind(String id) {
        return id == null ? null : kinds.get(id.toLowerCase(Locale.ROOT));
    }

    public long summoned() {
        return summoned;
    }

    public long downs() {
        return downs;
    }

    public int outCount() {
        return out.size();
    }

    // ------------------------------------------------------------------ loading

    public CompletableFuture<Void> loadShared() {
        return store.loadShared().thenAccept(all -> Bukkit.getScheduler().runTask(plugin, () -> {
            locks.clear();
            trust.clear();
            for (MountStore.Lock l : all.locks) {
                locks.put(l.entity(), l.owner());
            }
            all.trust.forEach((k, v) -> trust.put(k, new HashSet<>(v)));
        }));
    }

    public CompletableFuture<Void> load(Player player) {
        UUID id = player.getUniqueId();
        Account a = accounts.computeIfAbsent(id, k -> new Account());
        return store.load(id).thenAccept(list -> Bukkit.getScheduler().runTask(plugin, () -> {
            a.mounts.clear();
            a.mounts.addAll(list);
            a.loaded = true;
        }));
    }

    public void unload(UUID id) {
        dismiss(id);
        Account a = accounts.remove(id);
        if (a != null) {
            for (MountData m : a.mounts) {
                if (m.dirty) {
                    m.dirty = false;
                    store.save(m);
                }
            }
        }
    }

    public Account account(UUID id) {
        return accounts.get(id);
    }

    public boolean loaded(UUID id) {
        Account a = accounts.get(id);
        return a != null && a.loaded;
    }

    public List<MountData> owned(UUID id) {
        Account a = accounts.get(id);
        return a == null ? List.of() : List.copyOf(a.mounts);
    }

    public Optional<MountData> mount(UUID owner, long id) {
        Account a = accounts.get(owner);
        return a == null ? Optional.empty() : a.mounts.stream().filter(m -> m.id == id).findFirst();
    }

    public Optional<Out> outOf(UUID owner) {
        return Optional.ofNullable(out.get(owner));
    }

    public int garageLimit(Player p) {
        int best = settings.garageBase();
        for (var perm : p.getEffectivePermissions()) {
            String n = perm.getPermission();
            if (perm.getValue() && n.startsWith("nexusmounts.limit.")) {
                try {
                    best = Math.max(best, Integer.parseInt(n.substring(18)));
                } catch (NumberFormatException ignored) {
                    // not a limit node
                }
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ giving

    public CompletableFuture<GiveResult> give(Player player, String kindId, int speed, int jump, int health) {
        MountKind k = kind(kindId);
        Account a = accounts.get(player.getUniqueId());
        if (k == null) {
            return CompletableFuture.completedFuture(GiveResult.UNKNOWN_KIND);
        }
        if (a == null || !a.loaded) {
            return CompletableFuture.completedFuture(GiveResult.NOT_LOADED);
        }
        if (a.mounts.size() >= garageLimit(player)) {
            return CompletableFuture.completedFuture(GiveResult.GARAGE_FULL);
        }
        int max = settings.maxLevel();
        MountData m = new MountData(0, player.getUniqueId(), k.id(), k.name().replaceAll("<[^>]*>", ""), Math.min(max, Math.max(0, speed)), Math.min(max, Math.max(0, jump)),
                Math.min(max, Math.max(0, health)), System.currentTimeMillis(), 0);
        a.mounts.add(m); // counts against the limit while the insert runs
        return store.insert(m).handle((id, err) -> {
            if (err != null || id == null || id <= 0) {
                Bukkit.getScheduler().runTask(plugin, () -> a.mounts.remove(m));
                return GiveResult.NOT_LOADED;
            }
            MountData saved = new MountData(id, m.owner, m.kind, m.name, m.speed, m.jump, m.health, m.createdAt, 0);
            Bukkit.getScheduler().runTask(plugin, () -> {
                a.mounts.remove(m);
                a.mounts.add(saved);
            });
            return GiveResult.OK;
        });
    }

    public CompletableFuture<Boolean> release(Player player, long id) {
        Account a = accounts.get(player.getUniqueId());
        Optional<MountData> m = mount(player.getUniqueId(), id);
        if (a == null || m.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        Out o = out.get(player.getUniqueId());
        if (o != null && o.mount().id == id) {
            dismiss(player.getUniqueId());
        }
        a.mounts.remove(m.get());
        return store.delete(player.getUniqueId(), id).thenApply(v -> true);
    }

    // ------------------------------------------------------------------ summoning

    public Result summon(Player player, MountData m) {
        Account a = accounts.get(player.getUniqueId());
        if (a == null || !a.loaded) {
            return Result.NOT_LOADED;
        }
        if (!a.mounts.contains(m)) {
            return Result.NOT_YOURS;
        }
        MountKind k = kind(m.kind);
        if (k == null) {
            return Result.ERROR;
        }
        if (m.downedUntil > System.currentTimeMillis()) {
            return Result.DOWNED;
        }
        if (settings.disabledWorlds().contains(player.getWorld().getName())) {
            return Result.WORLD;
        }
        if (settings.dismountInCombat() && hooks.tagged(player.getUniqueId())) {
            return Result.COMBAT;
        }
        if (nexus.regions().denies(player.getLocation(), "mounts-ride", player)) {
            return Result.REGION;
        }
        if (!out.containsKey(player.getUniqueId()) && out.size() >= settings.activeCap()) {
            return Result.CAP;
        }
        dismiss(player.getUniqueId());
        AbstractHorse horse = spawn(player, m, k);
        if (horse == null) {
            return Result.ERROR;
        }
        out.put(player.getUniqueId(), new Out(m, horse, player.getUniqueId()));
        a.outId = m.id;
        a.stamina = settings.staminaMax();
        summoned++;
        horse.addPassenger(player);
        return Result.OK;
    }

    public void dismiss(UUID owner) {
        Out o = out.remove(owner);
        Account a = accounts.get(owner);
        if (a != null) {
            a.outId = 0;
        }
        if (o != null) {
            o.entity().eject();
            o.entity().remove();
            if (o.mount().dirty) {
                o.mount().dirty = false;
                store.save(o.mount());
            }
        }
    }

    private AbstractHorse spawn(Player owner, MountData m, MountKind k) {
        Class<? extends Entity> cls = k.entity().getEntityClass();
        Location at = owner.getLocation();
        if (cls == null || at.getWorld() == null) {
            return null;
        }
        Entity spawned = at.getWorld().spawn(at, cls, e -> {
            e.getPersistentDataContainer().set(markKey, PersistentDataType.STRING, owner.getUniqueId() + ":" + m.id);
            e.setPersistent(false);
            e.customName(net.kyori.adventure.text.Component.text(m.name));
            e.setCustomNameVisible(false);
            if (e instanceof AbstractHorse h) {
                h.setTamed(true);
                h.setOwner(owner);
                h.setAdult();
                h.getInventory().setSaddle(new ItemStack(Material.SADDLE));
                try {
                    h.setRemoveWhenFarAway(false);
                } catch (RuntimeException ignored) {
                    // not needed for a non-persistent mob
                }
                if (e instanceof Horse horse && !k.variant().isEmpty()) {
                    try {
                        horse.setColor(Horse.Color.valueOf(k.variant().toUpperCase(Locale.ROOT)));
                    } catch (IllegalArgumentException ignored) {
                        // keep the default colour
                    }
                }
            }
        });
        if (!(spawned instanceof AbstractHorse horse)) {
            spawned.remove();
            return null;
        }
        stat(horse, Attribute.MOVEMENT_SPEED, k.speedAt(m.speed));
        stat(horse, Attribute.JUMP_STRENGTH, k.jumpAt(m.jump));
        stat(horse, Attribute.MAX_HEALTH, k.healthAt(m.health));
        horse.setHealth(horse.getMaxHealth());
        return horse;
    }

    private static void stat(AbstractHorse h, Attribute attr, double value) {
        AttributeInstance i = h.getAttribute(attr);
        if (i != null) {
            i.setBaseValue(value);
        }
    }

    // ------------------------------------------------------------------ marking and ownership

    public boolean isMountEntity(Entity e) {
        return e.getPersistentDataContainer().has(markKey, PersistentDataType.STRING);
    }

    /** The owner of a mount this run is managing, else null (an unmanaged marked entity is a leftover). */
    public UUID ownerOf(Entity e) {
        String s = e.getPersistentDataContainer().get(markKey, PersistentDataType.STRING);
        if (s == null) {
            return null;
        }
        try {
            UUID owner = UUID.fromString(s.split(":")[0]);
            Out o = out.get(owner);
            return o != null && o.entity().getUniqueId().equals(e.getUniqueId()) ? owner : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public int purgeStray(List<Entity> entities) {
        int n = 0;
        for (Entity e : entities) {
            if (isMountEntity(e) && ownerOf(e) == null) {
                e.eject();
                e.remove();
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ names and upgrades

    public boolean validName(String name) {
        if (name == null) {
            return false;
        }
        String n = name.trim();
        return n.length() >= settings.nameMin() && n.length() <= settings.nameMax() && NAME.matcher(n).matches();
    }

    public boolean rename(Player player, MountData m, String name) {
        if (!validName(name) || mount(player.getUniqueId(), m.id).isEmpty()) {
            return false;
        }
        m.name = name.trim();
        Out o = out.get(player.getUniqueId());
        if (o != null && o.mount() == m) {
            o.entity().customName(net.kyori.adventure.text.Component.text(m.name));
        }
        store.save(m);
        m.dirty = false;
        return true;
    }

    public int level(MountData m, Stat s) {
        return switch (s) {
            case SPEED -> m.speed;
            case JUMP -> m.jump;
            case HEALTH -> m.health;
        };
    }

    public double upgradeCost(MountData m, Stat s) {
        return settings.upgradeCost() * (level(m, s) + 1);
    }

    public UpgradeResult upgrade(Player player, MountData m, Stat s) {
        if (level(m, s) >= settings.maxLevel()) {
            return UpgradeResult.MAXED;
        }
        double cost = upgradeCost(m, s);
        if (cost > 0) {
            if (!nexus.economy().isAvailable() || !nexus.economy().has(player, cost) || !nexus.economy().withdraw(player, cost).success()) {
                return UpgradeResult.NO_MONEY;
            }
        }
        set(m, s, level(m, s) + 1);
        store.save(m).whenComplete((v, err) -> {
            if (err != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    set(m, s, level(m, s) - 1);
                    if (cost > 0) {
                        nexus.economy().deposit(player, cost);
                    }
                });
            }
        });
        m.dirty = false;
        Out o = out.get(player.getUniqueId());
        MountKind k = kind(m.kind);
        if (o != null && o.mount() == m && k != null) {
            stat(o.entity(), Attribute.MOVEMENT_SPEED, k.speedAt(m.speed));
            stat(o.entity(), Attribute.JUMP_STRENGTH, k.jumpAt(m.jump));
            stat(o.entity(), Attribute.MAX_HEALTH, k.healthAt(m.health));
        }
        return UpgradeResult.OK;
    }

    private static void set(MountData m, Stat s, int v) {
        switch (s) {
            case SPEED -> m.speed = v;
            case JUMP -> m.jump = v;
            case HEALTH -> m.health = v;
        }
    }

    // ------------------------------------------------------------------ dash and stamina

    public int stamina(UUID id) {
        Account a = accounts.get(id);
        return a == null ? 0 : Math.min(a.stamina, settings.staminaMax());
    }

    /** F key while riding the own mount. False when there is not enough stamina or the player is not on their mount. */
    public boolean dash(Player p) {
        Out o = out.get(p.getUniqueId());
        Account a = accounts.get(p.getUniqueId());
        if (o == null || a == null || !o.entity().getPassengers().contains(p) || !grounded(o.entity())) {
            return false;
        }
        int have = Math.min(a.stamina, settings.staminaMax());
        if (have < settings.dashCost() || System.currentTimeMillis() - a.dashAt < 500) {
            return false;
        }
        a.stamina = have - settings.dashCost();
        a.dashAt = System.currentTimeMillis();
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) {
            return false;
        }
        o.entity().setVelocity(dir.normalize().multiply(settings.dashPower()).setY(0.25));
        o.entity().getWorld().spawnParticle(org.bukkit.Particle.CLOUD, o.entity().getLocation(), 12, 0.4, 0.1, 0.4, 0.02);
        return true;
    }

    /** Standing on something. The ground flag alone is whatever the rider's client last reported, so a block under the hooves counts too. */
    private static boolean grounded(AbstractHorse h) {
        return h.isOnGround() || h.getLocation().subtract(0, 0.3, 0).getBlock().isSolid();
    }

    /** Every second: stamina comes back and the bar is shown while riding. */
    public void staminaTick() {
        for (var e : accounts.entrySet()) {
            Account a = e.getValue();
            a.stamina = Math.min(settings.staminaMax(), (a.stamina == Integer.MAX_VALUE ? settings.staminaMax() : a.stamina) + settings.staminaRegenPerSecond());
            Out o = out.get(e.getKey());
            Player p = Bukkit.getPlayer(e.getKey());
            if (o != null && p != null && o.entity().getPassengers().contains(p)) {
                int filled = Math.round(10f * a.stamina / settings.staminaMax());
                p.sendActionBar(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize("<#4F8CFF>Stamina <#5CE1A0>" + "|".repeat(filled) + "<dark_gray>" + "|".repeat(10 - filled)));
            }
        }
    }

    /** Every second: nobody stays on a mount in combat or in a region that bans it, and a mount whose rider left goes home. */
    public void ruleTick() {
        for (Out o : new ArrayList<>(out.values())) {
            Player p = Bukkit.getPlayer(o.owner());
            if (p == null || !p.isOnline() || p.isDead()) {
                dismiss(o.owner());
                continue;
            }
            if (!o.entity().isValid()) {
                out.remove(o.owner());
                Account a = accounts.get(o.owner());
                if (a != null) {
                    a.outId = 0;
                }
                continue;
            }
            boolean riding = o.entity().getPassengers().contains(p);
            if (settings.dismountInCombat() && hooks.tagged(o.owner())) {
                dismiss(o.owner());
                messages.send(p, "combat-dismount");
            } else if (nexus.regions().denies(o.entity().getLocation(), "mounts-ride", p)) {
                dismiss(o.owner());
                messages.send(p, "summon.region");
            } else if (!riding && !o.entity().getWorld().equals(p.getWorld())) {
                dismiss(o.owner());
            } else if (!riding && o.entity().getLocation().distanceSquared(p.getLocation()) > 48 * 48) {
                dismiss(o.owner());
            }
        }
    }

    public void down(Player owner, Out o) {
        o.mount().downedUntil = System.currentTimeMillis() + settings.downedSeconds() * 1000L;
        downs++;
        MountData m = o.mount();
        dismiss(owner.getUniqueId());
        store.save(m);
        m.dirty = false;
        messages.send(owner, "downed", Placeholders.create().add("name", m.name).add("seconds", settings.downedSeconds()));
    }

    // ------------------------------------------------------------------ locks and trust

    public boolean trusted(UUID owner, UUID who) {
        Set<UUID> t = trust.get(owner);
        return t != null && t.contains(who);
    }

    public boolean setTrust(UUID owner, UUID friend, boolean on) {
        if (owner.equals(friend)) {
            return false;
        }
        if (on) {
            trust.computeIfAbsent(owner, k -> ConcurrentHashMap.newKeySet()).add(friend);
        } else if (trust.containsKey(owner)) {
            trust.get(owner).remove(friend);
        }
        store.setTrust(owner, friend, on);
        return true;
    }

    public Set<UUID> trustedBy(UUID owner) {
        return Set.copyOf(trust.getOrDefault(owner, Set.of()));
    }

    public UUID lockOwner(Entity e) {
        return locks.get(e.getUniqueId());
    }

    /** Whether this person may ride, hurt or open a locked horse. */
    public boolean mayUse(Entity horse, Player p) {
        UUID owner = locks.get(horse.getUniqueId());
        return owner == null || owner.equals(p.getUniqueId()) || trusted(owner, p.getUniqueId()) || p.hasPermission("nexusmounts.admin.others");
    }

    public LockResult lock(Player p, Entity e) {
        if (!settings.lockHorses()) {
            return LockResult.DISABLED;
        }
        if (!(e instanceof AbstractHorse h) || isMountEntity(e)) {
            return LockResult.NOT_HORSE;
        }
        if (!h.isTamed() || h.getOwner() == null || !h.getOwner().getUniqueId().equals(p.getUniqueId())) {
            return LockResult.NOT_TAMED;
        }
        if (locks.putIfAbsent(e.getUniqueId(), p.getUniqueId()) != null) {
            return LockResult.ALREADY;
        }
        store.addLock(e.getUniqueId(), p.getUniqueId());
        return LockResult.OK;
    }

    public boolean unlock(Player p, Entity e) {
        UUID owner = locks.get(e.getUniqueId());
        if (owner == null || !(owner.equals(p.getUniqueId()) || p.hasPermission("nexusmounts.admin.others"))) {
            return false;
        }
        locks.remove(e.getUniqueId());
        store.removeLock(e.getUniqueId());
        return true;
    }

    /** A dead locked horse leaves the table. */
    public void forgetLock(UUID entity) {
        if (locks.remove(entity) != null) {
            store.removeLock(entity);
        }
    }

    // ------------------------------------------------------------------ save and shutdown

    public void saveDirty() {
        for (Account a : accounts.values()) {
            for (MountData m : a.mounts) {
                if (m.dirty) {
                    m.dirty = false;
                    store.save(m);
                }
            }
        }
    }

    public void shutdown() {
        for (UUID id : new ArrayList<>(out.keySet())) {
            dismiss(id);
        }
        saveDirty();
    }

    public List<MountData> sorted(UUID id) {
        return owned(id);
    }

    public Map<String, Integer> levels(MountData m) {
        Map<String, Integer> r = new HashMap<>();
        r.put("speed", m.speed);
        r.put("jump", m.jump);
        r.put("health", m.health);
        return r;
    }
}
