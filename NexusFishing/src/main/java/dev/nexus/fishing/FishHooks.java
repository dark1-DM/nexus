package dev.nexus.fishing;

import dev.nexus.loot.LootContext;
import dev.nexus.loot.LootService;
import dev.nexus.seasons.SeasonService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;

/** Optional links to NexusSeasons and NexusLoot. Each is null when the plugin is not running. */
public final class FishHooks {

    private final Object seasons;
    private final Object loot;

    private FishHooks(Object seasons, Object loot) {
        this.seasons = seasons;
        this.loot = loot;
    }

    public static FishHooks create(PluginManager pm) {
        Object s = null;
        Object l = null;
        if (pm.isPluginEnabled("NexusSeasons")) {
            var r = Bukkit.getServicesManager().getRegistration(SeasonService.class);
            s = r == null ? null : r.getProvider();
        }
        if (pm.isPluginEnabled("NexusLoot")) {
            var r = Bukkit.getServicesManager().getRegistration(LootService.class);
            l = r == null ? null : r.getProvider();
        }
        return new FishHooks(s, l);
    }

    public static FishHooks none() {
        return new FishHooks(null, null);
    }

    public String season(String world) {
        return seasons instanceof SeasonService s && s.enabledIn(world) ? s.current(world).map(x -> x.id()).orElse(null) : null;
    }

    public double luckModifier(String world) {
        return seasons instanceof SeasonService s && s.enabledIn(world) ? s.modifier(world, "fishing-luck") : 1.0;
    }

    public boolean hasLoot() {
        return loot instanceof LootService;
    }

    /** Rolls a table for the player and gives the result. False when the table is unknown or Loot is missing. */
    public boolean rollAndGive(Player player, String table) {
        if (loot instanceof LootService l && l.table(table) != null) {
            var result = l.roll(table, LootContext.of(player));
            if (result != null) {
                l.give(player, result);
                return true;
            }
        }
        return false;
    }
}
