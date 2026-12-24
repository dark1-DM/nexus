package dev.nexus.menus;

import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers which panel sent a player to another plugin's command, so that the menu this opens gets a back button
 * that returns there. A menu opened by typing its own command has no trail and keeps a plain close button.
 * <p>
 * The hub and the admin dashboard run a plugin's command for the player; a few ticks later that plugin opens its
 * main menu, which is not given a parent by its own code. {@link Menu#open(Player)} asks this class for one.
 */
public final class PanelTrail {

    /** Long enough for a command that loads the player's data first, short enough not to catch a later, unrelated menu. */
    private static final long WINDOW_NANOS = 3_000_000_000L;

    private record Entry(Menu from, long expires) {
    }

    private static final Map<UUID, Entry> PENDING = new ConcurrentHashMap<>();

    private PanelTrail() {
    }

    /** Called just before a panel runs another plugin's command for {@code player}. */
    public static void mark(Player player, Menu from) {
        long now = System.nanoTime();
        PENDING.values().removeIf(entry -> entry.expires - now < 0);
        PENDING.put(player.getUniqueId(), new Entry(from, now + WINDOW_NANOS));
    }

    /**
     * The panel {@code opening} should return to, or null. Used once: the first menu a player opens after
     * {@link #mark} takes it. Menus of the plugin that owns the panel are skipped, they navigate on their own.
     */
    static Menu take(Player player, Menu opening) {
        Entry entry = PENDING.get(player.getUniqueId());
        if (entry == null) {
            return null;
        }
        if (entry.expires - System.nanoTime() < 0) {
            PENDING.remove(player.getUniqueId(), entry);
            return null;
        }
        if (entry.from == opening || entry.from.owner() == opening.owner()) {
            return null;
        }
        PENDING.remove(player.getUniqueId(), entry);
        return entry.from;
    }

    /** Forgets the player's trail, e.g. when they leave. */
    public static void clear(Player player) {
        PENDING.remove(player.getUniqueId());
    }
}
