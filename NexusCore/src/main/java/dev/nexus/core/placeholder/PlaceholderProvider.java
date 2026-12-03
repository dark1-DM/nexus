package dev.nexus.core.placeholder;

import org.bukkit.OfflinePlayer;

/**
 * Supplies values for {@code %nexus_<namespace>_<params>%} placeholders.
 */
@FunctionalInterface
public interface PlaceholderProvider {

    /**
     * @param player the player the placeholder is for (may be null for server-wide placeholders)
     * @param params everything after {@code %nexus_<namespace>_}, lower-cased
     * @return the value, or {@code null} if {@code params} is unknown
     */
    String resolve(OfflinePlayer player, String params);
}
