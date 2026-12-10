package dev.nexus.loot;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.Function;

/** Reads the season of NexusSeasons by reflection, so NexusLoot has no compile dependency on it and works without it. */
final class SeasonBridge {

    private SeasonBridge() {
    }

    static Function<Player, String> lookup(Plugin plugin) {
        try {
            Class<?> serviceClass = Class.forName("dev.nexus.seasons.SeasonService");
            Object service = plugin.getServer().getServicesManager().load(serviceClass);
            if (service == null) {
                return p -> null;
            }
            var current = serviceClass.getMethod("current", String.class);
            Class<?> seasonClass = Class.forName("dev.nexus.seasons.Season");
            var id = seasonClass.getMethod("id");
            return p -> {
                try {
                    Object opt = current.invoke(service, p.getWorld().getName());
                    if (opt instanceof java.util.Optional<?> o && o.isPresent()) {
                        return (String) id.invoke(o.get());
                    }
                } catch (ReflectiveOperationException ignored) {
                    // season stays unknown
                }
                return null;
            };
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().info("NexusSeasons is installed but its API was not found; season conditions are ignored.");
            return p -> null;
        }
    }
}
