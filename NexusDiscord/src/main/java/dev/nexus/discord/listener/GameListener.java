package dev.nexus.discord.listener;

import dev.nexus.core.event.NexusAuditEvent;
import dev.nexus.core.progress.KeyFilter;
import dev.nexus.discord.Formats;
import dev.nexus.discord.NexusDiscord;
import dev.nexus.discord.Text;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.List;

/** Joins, leaves, deaths, chat and admin actions to Discord. */
public final class GameListener implements Listener {

    private static final String SILENT = "nexusdiscord.silent-join";

    private final NexusDiscord plugin;

    public GameListener(NexusDiscord plugin) {
        this.plugin = plugin;
    }

    private Formats.Values player(Player p) {
        return plugin.discord().base().put("player", p.getName()).raw("uuid", p.getUniqueId())
                .raw("avatar", plugin.discord().avatar(p));
    }

    private boolean silent(Player p) {
        return p.hasPermission(SILENT) || dev.nexus.discord.ServerInfo.vanished(p);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (silent(p)) {
            return;
        }
        if (!p.hasPlayedBefore() && plugin.discord().enabled("first-join")) {
            int unique = plugin.uniquePlayers();
            plugin.discord().post("first-join", player(p).raw("unique", unique));
            return;
        }
        plugin.discord().post("join", player(p));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (!silent(p)) {
            plugin.discord().post("leave", player(p));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        String message = Text.plain(event.deathMessage());
        if (message.isBlank() || silent(p)) {
            return;
        }
        plugin.discord().post("death", player(p).put("message", message));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!plugin.discord().enabled("chat")) {
            return;
        }
        Player p = event.getPlayer();
        String message = Text.plain(event.message());
        if (message.isBlank()) {
            return;
        }
        boolean asPlayer = plugin.settingsFile().getBoolean("webhook-chat-as-player", true);
        plugin.discord().post("chat", player(p).put("message", message),
                asPlayer ? p.getName() : null, asPlayer ? plugin.discord().avatar(p) : null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAudit(NexusAuditEvent event) {
        if (!plugin.discord().enabled("staff-actions")) {
            return;
        }
        String action = event.getAction();
        List<String> actions = plugin.settingsFile().getStringList("events.staff-actions.actions");
        List<String> ignore = plugin.settingsFile().getStringList("events.staff-actions.ignore");
        if (!KeyFilter.parse(actions, null, "").matches(action)
                || (!ignore.isEmpty() && KeyFilter.parse(ignore, null, "").matches(action))) {
            return;
        }
        String details = event.getDetails() == null ? "" : event.getDetails();
        plugin.discord().post("staff-actions", plugin.discord().base()
                .put("action", action).put("actor", event.getActorName()).put("plugin", event.getPlugin())
                .put("target", event.getTarget() == null || event.getTarget().isBlank() ? "-" : event.getTarget())
                .put("details", details));
    }
}
