package dev.nexus.cosmetics;

import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Player;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Cosmetic pets: a harmless, invulnerable, non-persistent mob per player that walks after them (Paper pathfinder) and
 * is teleported when it falls behind. Pets can't be hurt, tamed, leashed, bred, picked up or used, never pick up
 * items or change blocks, and leftovers (after a crash) are removed when their chunk loads.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class PetManager implements Listener {

    private record Pet(Mob entity, Cosmetic cosmetic, Player previewFor, long previewEnd) {
    }

    private final NexusCosmetics plugin;
    private final NamespacedKey key;
    private final Map<UUID, Pet> pets = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Pet> previews = new java.util.concurrent.ConcurrentHashMap<>();

    PetManager(NexusCosmetics plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "pet");
    }

    /** Spawns (or replaces) the pet of {@code owner}. */
    void spawn(Player owner, Cosmetic cosmetic) {
        remove(owner.getUniqueId());
        if (!plugin.cosmetics().showsCosmetics(owner)) {
            return; // tick() spawns it once the owner can show cosmetics again
        }
        Mob mob = create(owner, cosmetic, null);
        if (mob != null) {
            pets.put(owner.getUniqueId(), new Pet(mob, cosmetic, null, 0));
            hideFromThoseWhoHide(mob, owner);
        }
    }

    /** A pet only {@code viewer} can see, for {@code ticks}. */
    void preview(Player viewer, Cosmetic cosmetic, int ticks) {
        Pet old = previews.remove(viewer.getUniqueId());
        if (old != null) {
            old.entity().remove();
        }
        Mob mob = create(viewer, cosmetic, viewer);
        if (mob != null) {
            previews.put(viewer.getUniqueId(), new Pet(mob, cosmetic, viewer, plugin.engine().tick() + ticks));
        }
    }

    private Mob create(Player owner, Cosmetic cosmetic, Player onlyFor) {
        PetSpec spec = cosmetic.pet();
        Location at = behind(owner);
        Class<? extends Entity> cls = spec.entity().getEntityClass();
        if (cls == null || at.getWorld() == null) {
            return null;
        }
        Entity spawned = at.getWorld().spawn(at, cls, e -> {
            if (onlyFor != null) {
                e.setVisibleByDefault(false);
            }
            e.getPersistentDataContainer().set(key, PersistentDataType.STRING, owner.getUniqueId().toString());
            e.setPersistent(false);
            e.setInvulnerable(true);
            e.setSilent(true);
            e.setGlowing(spec.glow());
            e.customName(plugin.messages().format(spec.name(), Placeholders.of("owner", owner.getName()), owner));
            e.setCustomNameVisible(true);
            if (e instanceof Mob m) {
                optional(() -> m.setRemoveWhenFarAway(false));
                optional(() -> m.setCanPickupItems(false));
                optional(() -> m.setCollidable(false));
                m.setTarget(null);
            }
            if (e instanceof Ageable a) {
                if (spec.baby()) {
                    a.setBaby();
                } else {
                    a.setAdult();
                }
                optional(() -> a.setAgeLock(true));
            }
            if (e instanceof Tameable t) {
                t.setTamed(false);
            }
            variant(e, spec.variant());
        });
        if (!(spawned instanceof Mob mob)) {
            spawned.remove();
            return null;
        }
        // Only follow its owner: no wandering, panicking or hunting goals.
        optional(() -> plugin.getServer().getMobGoals().removeAllGoals(mob));
        if (onlyFor != null) {
            onlyFor.showEntity(plugin, mob);
        }
        return mob;
    }

    private static void variant(Entity e, String variant) {
        if (variant.isEmpty()) {
            return;
        }
        try {
            if (e instanceof Fox f) {
                f.setFoxType(Fox.Type.valueOf(variant));
            } else if (e instanceof Rabbit r) {
                r.setRabbitType(Rabbit.Type.valueOf(variant));
            } else if (e instanceof Parrot p) {
                p.setVariant(Parrot.Variant.valueOf(variant));
            } else if (e instanceof Axolotl a) {
                a.setVariant(Axolotl.Variant.valueOf(variant));
            }
        } catch (IllegalArgumentException ignored) {
            // an unknown variant keeps the mob's default look
        }
    }

    private static Location behind(Player owner) {
        Location loc = owner.getLocation();
        org.bukkit.util.Vector back = loc.getDirection().setY(0);
        if (back.lengthSquared() < 1e-4) {
            back = new org.bukkit.util.Vector(0, 0, 1);
        }
        back.normalize().multiply(-1.5);
        Location at = loc.clone().add(back);
        at.setYaw(loc.getYaw());
        at.setPitch(0);
        return at;
    }

    /** Players hiding other players' cosmetics don't see this pet. */
    private void hideFromThoseWhoHide(Mob mob, Player owner) {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (p != owner) {
                PlayerState s = plugin.cosmetics().state(p.getUniqueId());
                if (s != null && s.hideOthers) {
                    p.hideEntity(plugin, mob);
                }
            }
        }
    }

    /** Applies a viewer's "hide others" choice to every pet. */
    void refreshVisibility(Player viewer, boolean hide) {
        for (Map.Entry<UUID, Pet> e : pets.entrySet()) {
            if (e.getKey().equals(viewer.getUniqueId())) {
                continue;
            }
            if (hide) {
                viewer.hideEntity(plugin, e.getValue().entity());
            } else {
                viewer.showEntity(plugin, e.getValue().entity());
            }
        }
    }

    void remove(UUID owner) {
        Pet pet = pets.remove(owner);
        if (pet != null) {
            pet.entity().remove();
        }
    }

    void removeAll() {
        pets.values().forEach(p -> p.entity().remove());
        previews.values().forEach(p -> p.entity().remove());
        pets.clear();
        previews.clear();
    }

    public Mob petOf(UUID owner) {
        Pet p = pets.get(owner);
        return p == null ? null : p.entity();
    }

    public int count() {
        return pets.size();
    }

    /** Follows, teleports, respawns and removes pets. Called by the effect engine. */
    void tick() {
        double tp = plugin.settingsFile().getDouble("pets.teleport-distance", 14);
        double follow = plugin.settingsFile().getDouble("pets.follow-distance", 3);
        double speed = plugin.settingsFile().getDouble("pets.speed", 1.2);
        CosmeticService service = plugin.cosmetics();
        for (Player owner : plugin.getServer().getOnlinePlayers()) {
            Cosmetic wanted = service.active(owner, CosmeticType.PET);
            Pet pet = pets.get(owner.getUniqueId());
            boolean show = wanted != null && service.showsCosmetics(owner);
            if (!show) {
                if (pet != null) {
                    remove(owner.getUniqueId());
                }
                continue;
            }
            if (pet == null || !pet.entity().isValid() || !pet.cosmetic().id().equals(wanted.id())) {
                spawn(owner, wanted);
                continue;
            }
            move(pet.entity(), owner, tp, follow, speed);
        }
        Iterator<Map.Entry<UUID, Pet>> it = pets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Pet> e = it.next();
            Player owner = plugin.getServer().getPlayer(e.getKey());
            if (owner == null || !owner.isOnline()) {
                e.getValue().entity().remove();
                it.remove();
            }
        }
        Iterator<Map.Entry<UUID, Pet>> pv = previews.entrySet().iterator();
        while (pv.hasNext()) {
            Pet p = pv.next().getValue();
            if (p.previewFor() == null || !p.previewFor().isOnline() || plugin.engine().tick() > p.previewEnd()) {
                p.entity().remove();
                pv.remove();
            } else {
                move(p.entity(), p.previewFor(), tp, follow, speed);
            }
        }
    }

    private void move(Mob mob, Player owner, double tp, double follow, double speed) {
        Location target = owner.getLocation();
        World world = target.getWorld();
        if (mob.getWorld() != world || mob.getLocation().distanceSquared(target) > tp * tp) {
            mob.teleport(behind(owner));
            return;
        }
        double dist = mob.getLocation().distanceSquared(target);
        optional(() -> {
            if (dist > follow * follow) {
                mob.getPathfinder().moveTo(owner, speed);
            } else {
                mob.getPathfinder().stopPathfinding();
            }
        });
    }

    public boolean isPet(Entity e) {
        return e != null && e.getPersistentDataContainer().has(key, PersistentDataType.STRING);
    }

    /** Removes pet mobs nobody tracks (left behind by a crash) in the given entities. */
    int sweep(Iterable<? extends Entity> entities) {
        int removed = 0;
        for (Entity e : entities) {
            if (isPet(e) && !tracked(e)) {
                e.remove();
                removed++;
            }
        }
        return removed;
    }

    private boolean tracked(Entity e) {
        for (Pet p : pets.values()) {
            if (p.entity().equals(e)) {
                return true;
            }
        }
        for (Pet p : previews.values()) {
            if (p.entity().equals(e)) {
                return true;
            }
        }
        return false;
    }

    private static void optional(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException ignored) {
            // not available on this server implementation (e.g. test servers)
        }
    }

    // ------------------------------------------------------------------ protection

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (isPet(event.getEntity()) || isPet(event.getTarget())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (isPet(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucket(PlayerBucketEntityEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onLeash(PlayerLeashEntityEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTame(EntityTameEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (isPet(event.getMother()) || isPet(event.getFather())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBlock(EntityChangeBlockEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) {
        if (isPet(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (isPet(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        int n = sweep(event.getEntities());
        if (n > 0) {
            plugin.getLogger().fine("Removed " + n + " leftover cosmetic pet(s) in chunk " + event.getChunk().getX()
                    + "," + event.getChunk().getZ() + ".");
        }
    }

    static String describe(Mob mob) {
        return mob.getType().name().toLowerCase(Locale.ROOT);
    }
}
