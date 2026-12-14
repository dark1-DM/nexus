package dev.nexus.portals;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Movement, teleports and the selection wand. */
public final class PortalListener implements Listener {

    /** A selection of two corners. */
    public static final class Selection {
        public String world;
        public int[] one;
        public int[] two;

        public boolean complete() {
            return world != null && one != null && two != null;
        }

        public int[] box() {
            return new int[]{one[0], one[1], one[2], two[0], two[1], two[2]};
        }
    }

    private final NexusPortals plugin;
    private final NamespacedKey wandKey;
    private final Map<UUID, Selection> selections = new HashMap<>();

    public PortalListener(NexusPortals plugin) {
        this.plugin = plugin;
        this.wandKey = new NamespacedKey(plugin, "wand");
    }

    public Selection selection(UUID player) {
        return selections.computeIfAbsent(player, k -> new Selection());
    }

    public ItemStack createWand() {
        Material m = Material.matchMaterial(plugin.settingsFile().getString("wand.material", "BLAZE_ROD"));
        ItemStack item = dev.nexus.core.item.ItemBuilder.of(m == null ? Material.BLAZE_ROD : m)
                .name(plugin.messages().text("wand.name", "<#4F8CFF>Portal wand", null))
                .lore(plugin.messages().raw("wand.lore"), dev.nexus.core.message.Placeholders.create()).build();
        item.editMeta(meta -> meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1));
        return item;
    }

    public boolean isWand(ItemStack item) {
        return item != null && item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        Location from = e.getFrom();
        if (to == null || (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()
                && from.getWorld() == to.getWorld())) {
            return;
        }
        plugin.portals().moved(e.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo() != null) {
            plugin.portals().landed(e.getPlayer(), e.getTo());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.portals().forget(e.getPlayer().getUniqueId());
        selections.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onWand(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null || !isWand(e.getItem())) {
            return;
        }
        Player p = e.getPlayer();
        if (!p.hasPermission("nexusportals.admin.create")) {
            return;
        }
        Action a = e.getAction();
        if (a != Action.LEFT_CLICK_BLOCK && a != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setCancelled(true);
        var b = e.getClickedBlock();
        Selection s = selection(p.getUniqueId());
        if (s.world != null && !s.world.equals(b.getWorld().getName())) {
            s.one = null;
            s.two = null;
        }
        s.world = b.getWorld().getName();
        int[] pos = {b.getX(), b.getY(), b.getZ()};
        boolean first = a == Action.LEFT_CLICK_BLOCK;
        if (first) {
            s.one = pos;
        } else {
            s.two = pos;
        }
        plugin.messages().send(p, first ? "wand.first" : "wand.second",
                dev.nexus.core.message.Placeholders.of("x", pos[0]).add("y", pos[1]).add("z", pos[2]));
    }
}
