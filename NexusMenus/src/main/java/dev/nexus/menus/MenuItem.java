package dev.nexus.menus;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.List;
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

    /**
     * An action that also does something on these click types. Bedrock forms have only one way to press a button,
     * so for such an action they ask which click is meant. Only list the types that apply to this viewer and entry.
     */
    public static Consumer<MenuClick> clicks(Consumer<MenuClick> action, ClickType... also) {
        return new Clicks(action, List.of(also));
    }

    /** {@link #clicks} when the other clicks apply, the plain action when they do not. */
    public static Consumer<MenuClick> clicksIf(boolean applies, Consumer<MenuClick> action, ClickType... also) {
        return applies ? clicks(action, also) : action;
    }

    /** The click types besides a left click that this item answers to. */
    public List<ClickType> also() {
        return action instanceof Clicks c ? c.types() : List.of();
    }

    private record Clicks(Consumer<MenuClick> action, List<ClickType> types) implements Consumer<MenuClick> {
        @Override
        public void accept(MenuClick click) {
            action.accept(click);
        }
    }
}
