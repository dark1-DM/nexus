package dev.nexus.npc;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Clicks, protection and chunk handling for NPC entities. */
public final class NpcListener implements Listener {

    private final NexusNPC plugin;

    public NpcListener(NexusNPC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRightClick(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) {
            // the off-hand copy of the same click is dropped, so an NPC does not fire twice
            if (plugin.npcs().of(e.getRightClicked()) != null) {
                e.setCancelled(true);
            }
            return;
        }
        Npc npc = plugin.npcs().of(e.getRightClicked());
        if (npc != null) {
            e.setCancelled(true);
            plugin.npcs().click(e.getPlayer(), npc, NpcAction.Click.RIGHT);
            return;
        }
        bridge(e.getPlayer(), e.getRightClicked(), NpcAction.Click.RIGHT);
    }

    /**
     * A hit on an NPC. The NPC entity is invulnerable, and the server stops an attack on an invulnerable entity before it
     * builds a damage event, so the click has to come from the event that is sent before the attack.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        Npc npc = plugin.npcs().of(e.getAttacked());
        if (npc != null) {
            e.setCancelled(true);
            plugin.npcs().click(e.getPlayer(), npc, NpcAction.Click.LEFT);
            return;
        }
        bridge(e.getPlayer(), e.getAttacked(), NpcAction.Click.LEFT);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLeftClick(EntityDamageByEntityEvent e) {
        if (plugin.npcs().of(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    /** A click on a Citizens NPC that a Nexus NPC is bound to runs that NPC's actions. Citizens still handles the click itself. */
    private void bridge(Player player, Entity clicked, NpcAction.Click click) {
        if (clicked == null || !clicked.hasMetadata("NPC")) {
            return;
        }
        String id = plugin.nexus().integrations().npcId(clicked);
        Npc npc = id == null ? null : plugin.npcs().boundTo(id);
        if (npc != null) {
            plugin.npcs().click(player, npc, click);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (plugin.npcs().of(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        plugin.npcs().spawnInChunk(e.getChunk());
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent e) {
        plugin.npcs().despawnInChunk(e.getChunk());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.npcs().forget(e.getPlayer().getUniqueId());
    }
}
