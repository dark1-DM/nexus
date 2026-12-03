package dev.nexus.discord.hook;

import dev.nexus.crates.event.CrateWinEvent;
import dev.nexus.discord.NexusDiscord;
import dev.nexus.discord.Text;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.Locale;

/** NexusCrates prizes. Only loaded when NexusCrates is enabled. */
public final class CrateHook implements Listener {

    private final NexusDiscord plugin;

    public CrateHook(NexusDiscord plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWin(CrateWinEvent event) {
        if (plugin.settingsFile().getBoolean("events.crate-win.only-broadcast", true) && !event.getReward().broadcast()) {
            return;
        }
        var p = event.getPlayer();
        plugin.discord().post("crate-win", plugin.discord().base().put("player", p.getName())
                .raw("avatar", plugin.discord().avatar(p))
                .put("crate", Text.mini(event.getCrate().displayName())).raw("crate_id", event.getCrate().id())
                .put("reward", Text.mini(event.getReward().name())).put("rarity", event.getReward().rarity())
                .raw("chance", String.format(Locale.ROOT, "%.2f", event.getChance())));
    }
}
