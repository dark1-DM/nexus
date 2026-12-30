package dev.nexus.guilds;

import org.bukkit.entity.Player;

/** Opens guild vaults for {@code /guild vault}. Registered as a Bukkit service by the plugin that stores them. */
public interface GuildVaultAccess {

    /** Shows the player a page of their guild's vault, or tells them why not. */
    void open(Player player, int page);
}
