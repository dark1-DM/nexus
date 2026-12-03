package dev.nexus.items;

import dev.nexus.core.item.CustomItemProvider;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;

/** Makes NexusItems items available everywhere in Nexus as {@code nexus:<id>} (rewards, kits, crates, shop, quests, menus). */
final class NexusItemProvider implements CustomItemProvider {

    private final NexusItems plugin;

    NexusItemProvider(NexusItems plugin) {
        this.plugin = plugin;
    }

    @Override
    public String namespace() {
        return "nexus";
    }

    @Override
    public boolean available() {
        return plugin.isEnabled();
    }

    @Override
    public ItemStack create(String id, int amount) {
        CustomItem item = plugin.catalog().get(id);
        return item == null ? null : plugin.factory().create(item, amount);
    }

    @Override
    public String identify(ItemStack item) {
        return plugin.factory().idOf(item);
    }

    @Override
    public Collection<String> ids() {
        return plugin.catalog().ids();
    }
}
