package dev.nexus.classes;

import org.bukkit.plugin.Plugin;

import java.util.UUID;

/**
 * Optional links to other Nexus plugins. They are looked up when used, so Classes also runs without them; the calls
 * that touch another plugin's classes sit behind {@code isPluginEnabled} checks.
 */
public final class Bridges {

    private final Plugin plugin;

    public Bridges(Plugin plugin) {
        this.plugin = plugin;
    }

    public boolean inCombat(UUID id) {
        if (!plugin.getServer().getPluginManager().isPluginEnabled("NexusCombat")) {
            return false;
        }
        return Combat.tagged(plugin, id);
    }

    public void count(String name) {
        if (plugin.getServer().getPluginManager().isPluginEnabled("NexusAnalytics")) {
            Analytics.count(plugin, name);
        }
    }

    private static final class Combat {
        static boolean tagged(Plugin plugin, UUID id) {
            dev.nexus.combat.NexusCombat combat = (dev.nexus.combat.NexusCombat) plugin.getServer().getPluginManager().getPlugin("NexusCombat");
            return combat != null && combat.combat() != null && combat.combat().isTagged(id);
        }
    }

    private static final class Analytics {
        static void count(Plugin plugin, String name) {
            dev.nexus.analytics.AnalyticsService service = plugin.getServer().getServicesManager().load(dev.nexus.analytics.AnalyticsService.class);
            if (service != null) {
                service.count(name);
            }
        }
    }
}
