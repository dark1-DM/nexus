package dev.nexus.kits.editor;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.kits.Kit;
import dev.nexus.kits.NexusKits;
import dev.nexus.menus.Menu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * A free chest (6 rows) holding a kit's items. Staff move items in and out like a normal chest; closing it saves
 * the contents as the kit's items (money, xp and commands of the kit are kept). This is deliberately not a
 * NexusMenus menu, because menus block taking and placing items.
 */
public final class KitItemsEditor implements InventoryHolder {

    private final NexusKits plugin;
    private final String kitId;
    private final Menu parent;
    private final Inventory inventory;
    private boolean saved;

    private KitItemsEditor(NexusKits plugin, Kit kit, Menu parent) {
        this.plugin = plugin;
        this.kitId = kit.id();
        this.parent = parent;
        String title = plugin.messages().file().getString("editor.items-title", "<dark_gray>Kit items: <kit>")
                .replace("<kit>", TextFormatter.escape(kit.id()));
        this.inventory = Bukkit.createInventory(this, 54, TextFormatter.parse(title));
        int slot = 0;
        for (ItemStack item : kit.rewards().itemCopies()) {
            if (slot >= 54) {
                break;
            }
            inventory.setItem(slot++, item);
        }
    }

    public static void open(NexusKits plugin, Player player, Kit kit, Menu parent) {
        KitItemsEditor editor = new KitItemsEditor(plugin, kit, parent);
        player.openInventory(editor.inventory);
        plugin.messages().send(player, "editor.items-hint", Placeholders.of("kit", kit.id()));
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public String kitId() {
        return kitId;
    }

    /** Writes the chest contents to kits.yml once. */
    void save(Player player) {
        if (saved) {
            return;
        }
        saved = true;
        if (plugin.catalog().get(kitId) == null) {
            // Deleted while the chest was open: hand the items back instead of losing them.
            for (ItemStack item : inventory.getContents()) {
                if (item != null && !item.getType().isAir()) {
                    player.getInventory().addItem(item).values()
                            .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
                }
            }
            inventory.clear();
            return;
        }
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack item : inventory.getContents()) {
            if (item != null && !item.getType().isAir()) {
                items.add(item.clone());
            }
        }
        Kit kit = plugin.catalog().get(kitId);
        plugin.catalog().saveItems(kitId, items, kit == null ? Material.CHEST : kit.icon());
        inventory.clear();
        plugin.messages().send(player, "admin.items-set", Placeholders.of("kit", kitId, "count", items.size()));
    }

    /**
     * Saves every open kit item chest and closes it (plugin disable or reload). Returns how many were saved.
     */
    public static int saveAllOpen(NexusKits plugin) {
        int saved = 0;
        for (Player online : plugin.getServer().getOnlinePlayers()) {
            Inventory top = online.getOpenInventory().getTopInventory();
            if (top != null && top.getHolder(false) instanceof KitItemsEditor editor) {
                editor.save(online);
                online.closeInventory(InventoryCloseEvent.Reason.PLUGIN);
                saved++;
            }
        }
        return saved;
    }

    /** Saves on close and goes back to the kit's editor. */
    public static final class EditorListener implements Listener {

        private final NexusKits plugin;

        public EditorListener(NexusKits plugin) {
            this.plugin = plugin;
        }

        @EventHandler
        public void onClose(InventoryCloseEvent event) {
            if (!(event.getInventory().getHolder(false) instanceof KitItemsEditor editor)
                    || !(event.getPlayer() instanceof Player player)) {
                return;
            }
            editor.save(player);
            if (editor.parent != null && event.getReason() != InventoryCloseEvent.Reason.DISCONNECT
                    && event.getReason() != InventoryCloseEvent.Reason.PLUGIN) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (player.isOnline() && plugin.catalog().get(editor.kitId) != null) {
                        editor.parent.open(player);
                    }
                });
            }
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            Inventory top = event.getPlayer().getOpenInventory().getTopInventory();
            if (top != null && top.getHolder(false) instanceof KitItemsEditor editor) {
                editor.save(event.getPlayer());
            }
        }
    }
}
