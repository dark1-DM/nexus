package dev.nexus.combat;

import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Combat-log stand-ins ({@code combat-log.npc}): a player who logs out in combat leaves a body (a mob with no AI, their
 * name and armour) for a while. Killing it drops the player's items and XP there, and the player loses them on their
 * next join; if it survives, or the player comes back first, they keep everything. Bodies are never saved with the
 * world; on shutdown they are removed and the players keep their items.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class LogoutNpcs implements Listener {

    /** Player data key (namespace "combat"): the player's body was killed while they were away. */
    public static final String KILLED_KEY = "logout-killed";

    private record Body(UUID owner, String name, String opponent, ItemStack[] contents, int xp, BukkitTask timer) {
    }

    private final NexusCombat plugin;
    private final Map<UUID, Body> bodies = new HashMap<>();
    private final Map<UUID, UUID> byOwner = new HashMap<>();
    /** Killed this uptime (the database flag covers restarts). */
    private final Set<UUID> killed = new HashSet<>();

    public LogoutNpcs(NexusCombat plugin) {
        this.plugin = plugin;
    }

    public boolean hasBody(UUID owner) {
        return byOwner.containsKey(owner);
    }

    public Entity body(UUID owner) {
        UUID id = byOwner.get(owner);
        return id == null ? null : plugin.getServer().getEntity(id);
    }

    /** Leaves a body where the player logged out. */
    public void spawn(Player player, String opponent) {
        remove(player.getUniqueId());
        CombatSettings s = plugin.combat().settings();
        Location at = player.getLocation();
        Entity e = at.getWorld().spawnEntity(at, s.npcType());
        if (!(e instanceof LivingEntity body)) {
            e.remove();
            return;
        }
        body.customName(plugin.messages().get("combat-log.npc-name", Placeholders.of("player", player.getName()), player));
        body.setCustomNameVisible(true);
        body.setPersistent(false);
        optional(() -> body.setRemoveWhenFarAway(false)); // hostile mobs would despawn when nobody is near
        body.setSilent(true);
        body.setAI(false);
        optional(() -> body.setCanPickupItems(false));
        if (body instanceof Mob mob) {
            mob.setTarget(null);
        }
        var maxHealth = body.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(Math.max(1, player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) == null ? 20
                    : player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()));
        }
        body.setHealth(Math.max(1, Math.min(player.getHealth(), maxHealth == null ? 20 : maxHealth.getValue())));
        EntityEquipment eq = body.getEquipment();
        if (eq != null) {
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                    EquipmentSlot.FEET, EquipmentSlot.HAND}) {
                ItemStack item = player.getInventory().getItem(slot);
                eq.setItem(slot, item == null ? null : item.clone());
                eq.setDropChance(slot, 0f);
            }
        }
        ItemStack[] contents = player.getInventory().getContents().clone();
        for (int i = 0; i < contents.length; i++) {
            contents[i] = contents[i] == null ? null : contents[i].clone();
        }
        int xp = (int) Math.min(Integer.MAX_VALUE, dev.nexus.core.util.Experience.total(player));
        long ticks = s.npcSeconds() * 20L;
        UUID owner = player.getUniqueId();
        BukkitTask timer = plugin.getServer().getScheduler().runTaskLater(plugin, () -> remove(owner), ticks);
        bodies.put(body.getUniqueId(), new Body(owner, player.getName(), opponent, contents, xp, timer));
        byOwner.put(owner, body.getUniqueId());
    }

    /** Settings that only matter on a real server (some test servers don't have them). */
    private static void optional(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException ignored) {
            // not available on this server implementation
        }
    }

    /** Removes a player's body (they keep their items). */
    public void remove(UUID owner) {
        UUID id = byOwner.remove(owner);
        if (id == null) {
            return;
        }
        Body b = bodies.remove(id);
        if (b != null) {
            b.timer().cancel();
        }
        Entity e = plugin.getServer().getEntity(id);
        if (e != null) {
            e.remove();
        }
    }

    public void removeAll() {
        for (UUID owner : Set.copyOf(byOwner.keySet())) {
            remove(owner);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(EntityDeathEvent event) {
        Body b = bodies.remove(event.getEntity().getUniqueId());
        if (b == null) {
            return;
        }
        byOwner.remove(b.owner());
        b.timer().cancel();
        // Mark first, then drop: a crash in between can't hand the items out twice.
        killed.add(b.owner());
        plugin.nexus().players().setData(b.owner(), CombatService.DATA_NS, KILLED_KEY, String.valueOf(System.currentTimeMillis()));
        event.getDrops().clear();
        event.setDroppedExp(0);
        Location at = event.getEntity().getLocation();
        for (ItemStack item : b.contents()) {
            if (item != null && !item.getType().isAir()) {
                event.getDrops().add(item);
            }
        }
        if (b.xp() > 0) {
            at.getWorld().spawn(at, ExperienceOrb.class, orb -> orb.setExperience(Math.min(b.xp(), 2000)));
        }
        Player killer = event.getEntity().getKiller();
        plugin.messages().broadcast("combat-log.npc-killed", Placeholders.of("player", b.name(),
                "killer", killer == null ? plugin.messages().file().getString("format.unknown", "something") : killer.getName()));
    }

    /** Villagers can't be traded with, zombies can't turn into drowned, and so on. */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (bodies.containsKey(event.getRightClicked().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (bodies.containsKey(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /** On join (after their combat data loaded): remove their body, or take what they lost while away. */
    public void joined(Player player, boolean killedFlag) {
        UUID id = player.getUniqueId();
        if (byOwner.containsKey(id)) {
            remove(id);
            plugin.messages().send(player, "combat-log.npc-survived");
            return;
        }
        if (killed.remove(id) || killedFlag) {
            player.getInventory().clear();
            player.setExp(0);
            player.setLevel(0);
            player.setTotalExperience(0);
            plugin.nexus().players().removeData(id, CombatService.DATA_NS, KILLED_KEY);
            plugin.messages().send(player, "combat-log.npc-was-killed");
            player.setHealth(0);
        }
    }

    public int count() {
        return bodies.size();
    }
}
