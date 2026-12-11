package dev.nexus.moderation;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Level;

/** Keeps banned players out, silences muted ones. */
public final class ModerationListener implements Listener {

    private final Plugin plugin;
    private final ModerationService service;
    private final MessageBundle messages;

    public ModerationListener(Plugin plugin, ModerationService service, MessageBundle messages) {
        this.plugin = plugin;
        this.service = service;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        long now = System.currentTimeMillis();
        try {
            Optional<Punishment> ban = service.store().activeNow(event.getUniqueId(), PunishmentType.BAN, now);
            if (ban.isPresent()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, service.banScreen(ban.get()));
                return;
            }
            service.store().activeNow(event.getUniqueId(), PunishmentType.MUTE, now).ifPresent(m -> service.cacheMute(event.getUniqueId(), m));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not check bans for " + event.getName() + "; letting them in.", e);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.forget(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Optional<Punishment> mute = service.mute(event.getPlayer().getUniqueId());
        if (mute.isPresent()) {
            event.setCancelled(true);
            tell(event.getPlayer(), mute.get());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Optional<Punishment> mute = service.mute(event.getPlayer().getUniqueId());
        if (mute.isEmpty() || service.blockedCommands().isEmpty()) {
            return;
        }
        String label = event.getMessage().substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        if (service.blockedCommands().contains(label)) {
            event.setCancelled(true);
            tell(event.getPlayer(), mute.get());
        }
    }

    private void tell(org.bukkit.entity.Player player, Punishment mute) {
        messages.send(player, "notice.you-are-muted", Placeholders.create().add("reason", mute.reason())
                .add("duration", mute.permanent() ? "permanent" : Durations.format(mute.expiresAt() - System.currentTimeMillis())));
    }
}
