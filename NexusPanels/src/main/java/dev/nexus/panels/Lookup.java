package dev.nexus.panels;

import org.bukkit.OfflinePlayer;

import java.util.regex.Pattern;

/** Reads Nexus placeholders (the same ones scoreboards and chat use) as plain text. */
public final class Lookup {

    private static final Pattern CODES = Pattern.compile("[§&][0-9a-fk-or]|§x(§[0-9a-f]){6}", Pattern.CASE_INSENSITIVE);

    private Lookup() {
    }

    /** The value of {@code namespace_name} for the player, or "-" when no plugin answers or the answer is empty. */
    public static String value(NexusPanels plugin, OfflinePlayer player, String id) {
        String value;
        try {
            value = plugin.nexus().placeholders().resolve(player, id);
        } catch (RuntimeException e) {
            value = null;
        }
        return plain(value);
    }

    static String plain(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        String stripped = CODES.matcher(value).replaceAll("").trim();
        return stripped.isEmpty() ? "-" : stripped;
    }

    /** The value as a whole number, or {@code fallback} when it is not one. */
    public static long number(NexusPanels plugin, OfflinePlayer player, String id, long fallback) {
        try {
            return Long.parseLong(value(plugin, player, id));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
