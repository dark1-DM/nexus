package dev.nexus.cosmetics.hook;

import dev.nexus.cosmetics.NexusCosmetics;
import dev.nexus.crates.event.CrateWinEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Victory effect for crate prizes that are broadcast. Only loaded when NexusCrates is enabled. */
public final class CrateHook implements Listener {

    private final NexusCosmetics plugin;

    public CrateHook(NexusCosmetics plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWin(CrateWinEvent event) {
        if (event.getReward().broadcast() && plugin.settingsFile().getBoolean("victory.triggers.crate-win", true)) {
            plugin.cosmetics().victory(event.getPlayer(), false);
        }
    }
}
