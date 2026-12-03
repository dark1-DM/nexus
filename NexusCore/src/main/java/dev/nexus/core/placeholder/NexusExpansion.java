package dev.nexus.core.placeholder;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/** PlaceholderAPI expansion {@code %nexus_<namespace>_<params>%}. Only loaded when PlaceholderAPI is installed. */
final class NexusExpansion extends PlaceholderExpansion {

    private final Plugin plugin;
    private final PlaceholderService service;

    NexusExpansion(Plugin plugin, PlaceholderService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "nexus";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Nexus";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        return service.resolve(player, params);
    }
}
