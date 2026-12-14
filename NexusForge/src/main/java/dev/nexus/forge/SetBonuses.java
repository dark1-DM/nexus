package dev.nexus.forge;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Set bonuses from the worn pieces. They are transient attribute modifiers on the player, taken off again on quit,
 * reload and shutdown, so they never end up in the player file.
 */
public final class SetBonuses implements Listener {

    private final Plugin plugin;
    private final Supplier<ForgeSettings> settings;
    private final Function<ItemStack, String> itemId;
    private final String namespace;

    public SetBonuses(Plugin plugin, Supplier<ForgeSettings> settings, Function<ItemStack, String> itemId) {
        this.plugin = plugin;
        this.settings = settings;
        this.itemId = itemId;
        this.namespace = plugin.getName().toLowerCase(Locale.ROOT);
    }

    /** How many pieces of each set the player wears. */
    public Map<String, Integer> worn(Player player) {
        Map<String, Integer> counts = new HashMap<>();
        for (ItemStack piece : player.getInventory().getArmorContents()) {
            String id = piece == null || piece.getType().isAir() ? null : itemId.apply(piece);
            if (id == null) {
                continue;
            }
            for (ForgeSettings.SetDef set : settings.get().sets().values()) {
                if (set.items().contains(id.toLowerCase(Locale.ROOT))) {
                    counts.merge(set.id(), 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    public void refresh(Player player) {
        clear(player);
        Map<String, Integer> worn = worn(player);
        double cap = settings.get().setCap();
        for (Map.Entry<String, Integer> e : worn.entrySet()) {
            ForgeSettings.SetDef set = settings.get().sets().get(e.getKey());
            if (set == null) {
                continue;
            }
            int i = 0;
            for (ForgeSettings.SetBonus b : set.bonuses()) {
                i++;
                if (e.getValue() < b.pieces()) {
                    continue;
                }
                AttributeInstance inst = player.getAttribute(b.attribute());
                if (inst == null) {
                    continue;
                }
                double amount = b.operation() == AttributeModifier.Operation.ADD_NUMBER ? Math.min(cap, b.amount()) : b.amount();
                inst.addTransientModifier(new AttributeModifier(new NamespacedKey(plugin, "set_" + set.id() + "_" + i), amount, b.operation(), EquipmentSlotGroup.ANY));
            }
        }
    }

    public void clear(Player player) {
        for (Attribute attr : org.bukkit.Registry.ATTRIBUTE) {
            AttributeInstance inst = player.getAttribute(attr);
            if (inst == null) {
                continue;
            }
            for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
                if (m.getKey().getNamespace().equals(namespace) && m.getKey().getKey().startsWith("set_")) {
                    inst.removeModifier(m);
                }
            }
        }
        AttributeInstance health = player.getAttribute(Attribute.MAX_HEALTH);
        if (health != null && player.getHealth() > health.getValue()) {
            player.setHealth(health.getValue());
        }
    }

    public void refreshAll() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            refresh(p);
        }
    }

    public void clearAll() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            clear(p);
        }
    }

    @EventHandler
    public void onArmor(PlayerArmorChangeEvent event) {
        // The event fires before the slot holds the new piece, so look one tick later.
        Player p = event.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                refresh(p);
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        refresh(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }
}
