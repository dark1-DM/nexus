package dev.nexus.core.item;

import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.List;

/**
 * A source of custom items addressed as {@code namespace:id}, e.g. {@code nexus:ruby_sword} (NexusItems),
 * {@code itemsadder:myitems:ruby}, {@code mmoitems:SWORD:FIRE_BLADE} or {@code mythicmobs:SkeletonKingSword}.
 * The other plugin keeps making and owning its items; Nexus only asks it for them by id.
 */
public interface CustomItemProvider {

    /** Lower-case prefix, e.g. "itemsadder". */
    String namespace();

    /** True when the plugin behind it is installed, enabled and allowed in integrations.yml. */
    boolean available();

    /** A new stack of the item, or null when the id is unknown (or the plugin has not loaded its items yet). */
    ItemStack create(String id, int amount);

    /** The id (without namespace) of this provider's item, or null when the stack is not one of its items. */
    String identify(ItemStack item);

    /** Known ids, for tab completion and admin lists (may be empty). */
    default Collection<String> ids() {
        return List.of();
    }
}
