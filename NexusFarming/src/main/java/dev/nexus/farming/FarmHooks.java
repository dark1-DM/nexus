package dev.nexus.farming;

import dev.nexus.seasons.SeasonService;
import org.bukkit.plugin.PluginManager;

/** Optional NexusSeasons link. Without it every crop counts as in season and no modifiers apply. */
public final class FarmHooks {

    private final Object seasons;

    private FarmHooks(Object seasons) {
        this.seasons = seasons;
    }

    public static FarmHooks create(PluginManager pm) {
        if (pm.isPluginEnabled("NexusSeasons")) {
            var reg = org.bukkit.Bukkit.getServicesManager().getRegistration(SeasonService.class);
            if (reg != null) {
                return new FarmHooks(reg.getProvider());
            }
        }
        return new FarmHooks(null);
    }

    public static FarmHooks none() {
        return new FarmHooks(null);
    }

    /** Id of the current season in the world, or null when seasons are not running there. */
    public String season(String world) {
        if (seasons instanceof SeasonService s && s.enabledIn(world)) {
            return s.current(world).map(x -> x.id()).orElse(null);
        }
        return null;
    }

    public double modifier(String world, String key) {
        return seasons instanceof SeasonService s && s.enabledIn(world) ? s.modifier(world, key) : 1.0;
    }

    public String display(String world) {
        if (seasons instanceof SeasonService s && s.enabledIn(world)) {
            return s.current(world).map(x -> x.display()).orElse("");
        }
        return "";
    }
}
