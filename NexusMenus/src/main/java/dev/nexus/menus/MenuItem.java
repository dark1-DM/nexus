package dev.nexus.menus;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * An item in a menu with an optional click action.
 *
 * @param also click types besides a left click that do something else. Bedrock forms have only one way to press a
 *             button, so they ask which of these is meant.
 */
public record MenuItem(ItemStack item, Consumer<MenuClick> action, List<ClickType> also) {

    public MenuItem {
        also = List.copyOf(also);
    }

    public MenuItem(ItemStack item, Consumer<MenuClick> action) {
        this(item, action, List.of());
    }

    public static MenuItem display(ItemStack item) {
        return new MenuItem(item, null);
    }

    public static MenuItem of(ItemStack item, Consumer<MenuClick> action) {
        return new MenuItem(item, action);
    }

    /** The same item, also answering to these click types. Only list the ones that apply to this viewer and entry. */
    public MenuItem also(ClickType... types) {
        List<ClickType> all = new ArrayList<>(also);
        all.addAll(List.of(types));
        return new MenuItem(item, action, all);
    }
}
