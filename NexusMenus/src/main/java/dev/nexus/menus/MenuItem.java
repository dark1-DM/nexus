package dev.nexus.menus;

import org.bukkit.inventory.ItemStack;

import java.util.function.Consumer;

/**
 * An item in a menu with an optional click action.
 */
public record MenuItem(ItemStack item, Consumer<MenuClick> action) {

    public static MenuItem display(ItemStack item) {
        return new MenuItem(item, null);
    }

    public static MenuItem of(ItemStack item, Consumer<MenuClick> action) {
        return new MenuItem(item, action);
    }
}
