package dev.nexus.quests.listener;

import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.ObjectiveType;
import dev.nexus.quests.Quest;
import dev.nexus.quests.menu.NpcMenu;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.List;

/**
 * Feeds game actions into quest progress. Block, kill, craft and similar actions come from NexusCore's shared
 * {@link NexusProgressEvent} (counted once, after protection plugins decided, with player-placed blocks tracked by
 * NexusCore); COLLECT, VISIT and NPC objectives are handled here.
 */
public final class QuestListener implements Listener {

    private final NexusQuests plugin;
    private boolean visits;

    public QuestListener(NexusQuests plugin) {
        this.plugin = plugin;
        this.visits = plugin.quests().hasVisitObjectives();
    }

    /** Re-checks whether moves need watching (after a reload or an editor change). */
    public void refresh() {
        this.visits = plugin.quests().hasVisitObjectives();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onProgress(NexusProgressEvent event) {
        Player p = event.player();
        String key = event.key();
        int n = event.amount();
        boolean ignorePlaced = plugin.settingsFile().getBoolean("tracking.ignore-placed-blocks", true);
        switch (event.type()) {
            case BLOCK_BREAK -> {
                if (!event.playerPlaced() || !ignorePlaced) {
                    plugin.quests().track(p, ObjectiveType.MINE, key, n);
                }
                plugin.quests().track(p, ObjectiveType.BREAK, key, n);
            }
            case HARVEST -> {
                if (!event.playerPlaced()) {
                    plugin.quests().track(p, ObjectiveType.FARM, key, n);
                }
            }
            case MOB_KILL, PLAYER_KILL -> plugin.quests().track(p, ObjectiveType.KILL, key, n);
            case FISH -> plugin.quests().track(p, ObjectiveType.FISH, key, n);
            case CRAFT -> plugin.quests().track(p, ObjectiveType.CRAFT, key, n);
            case SMELT -> plugin.quests().track(p, ObjectiveType.SMELT, key, n);
            case BREED -> plugin.quests().track(p, ObjectiveType.BREED, key, n);
            case TAME -> plugin.quests().track(p, ObjectiveType.TAME, key, n);
            case BLOCK_PLACE -> plugin.quests().track(p, ObjectiveType.PLACE, key, n);
            case CONSUME -> plugin.quests().track(p, ObjectiveType.CONSUME, key, n);
            case ENCHANT -> plugin.quests().track(p, ObjectiveType.ENCHANT, key, n);
            default -> {
                // not a quest objective
            }
        }
    }

    /** MythicMobs mobs also count as {@code mythicmobs:<MobType>} for KILL objectives. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onMythicKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer == null) {
            return;
        }
        String type = plugin.nexus().integrations().mythicMobType(event.getEntity());
        if (type != null) {
            plugin.quests().track(killer, ObjectiveType.KILL, "mythicmobs:" + type, 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player p) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    plugin.quests().updateCollect(p);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player p) {
            plugin.quests().updateCollect(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!visits || event.getTo() == null || event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockY() == event.getTo().getBlockY() && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) {
            return;
        }
        plugin.quests().checkVisit(event.getPlayer());
    }

    /** Teleporting into a VISIT area counts too (a teleport is not a move event). Checked once the player is there. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (!visits) {
            return;
        }
        Player p = event.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                plugin.quests().checkVisit(p);
            }
        });
    }

    /** Right-clicking a Citizens NPC: NPC objectives, turning in quests and the NPC's quest menu. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onNpc(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Entity e = event.getRightClicked();
        if (!e.hasMetadata("NPC")) {
            return;
        }
        String id = plugin.nexus().integrations().npcId(e);
        net.kyori.adventure.text.Component shown = e.customName() != null ? e.customName() : e.name();
        String name = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(shown);
        String key = id != null ? id : name;
        Player p = event.getPlayer();
        List<Quest> quests = plugin.quests().interactNpc(p, key, name);
        if (!quests.isEmpty() && plugin.settingsFile().getBoolean("npcs.open-menu", true)) {
            event.setCancelled(true);
            new NpcMenu(plugin, p, key, name).open(p);
        }
    }
}
