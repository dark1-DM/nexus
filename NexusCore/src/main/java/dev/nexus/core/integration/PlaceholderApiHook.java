package dev.nexus.core.integration;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.OfflinePlayer;

/** PlaceholderAPI access. Only loaded when PlaceholderAPI is installed. */
final class PlaceholderApiHook {

    private PlaceholderApiHook() {
    }

    static String apply(OfflinePlayer player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }
}
