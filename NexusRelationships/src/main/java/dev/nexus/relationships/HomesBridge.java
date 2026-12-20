package dev.nexus.relationships;

import dev.nexus.homes.HomeService;
import dev.nexus.homes.NexusHomes;
import org.bukkit.plugin.Plugin;

/** The only place that touches NexusHomes classes, so the plugin still loads without it. */
final class HomesBridge {

    private HomesBridge() {
    }

    static HomeService find(Plugin plugin) {
        Plugin other = plugin.getServer().getPluginManager().getPlugin("NexusHomes");
        return other instanceof NexusHomes h && h.isEnabled() ? h.homes() : null;
    }
}
