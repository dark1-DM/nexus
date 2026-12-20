package dev.nexus.bosses;

import dev.nexus.notifications.Channel;
import dev.nexus.notifications.NotificationCategory;
import dev.nexus.notifications.NotificationService;
import dev.nexus.notifications.Priority;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Map;
import java.util.Set;

/** Sends boss news through NexusNotifications. Only created when that plugin is running. */
final class NotificationsHook {

    private final NotificationService service;
    private final String category;

    private NotificationsHook(NotificationService service, String category) {
        this.service = service;
        this.category = category;
    }

    static NotificationsHook create(org.bukkit.plugin.Plugin plugin, String category) {
        RegisteredServiceProvider<NotificationService> reg = plugin.getServer().getServicesManager().getRegistration(NotificationService.class);
        if (reg == null) {
            return null;
        }
        NotificationService s = reg.getProvider();
        s.registerCategory(new NotificationCategory(category, "World bosses", Set.of(Channel.CHAT, Channel.SOUND), Priority.NORMAL, null, false));
        return new NotificationsHook(s, category);
    }

    void broadcast(String text) {
        service.broadcast(category, text, Map.of());
    }
}
