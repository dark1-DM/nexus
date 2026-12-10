package dev.nexus.notifications;

import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Values from config.yml. */
public record NotificationSettings(String prefix, int maxPerMinute, int coalesceSeconds, int inboxSize, int pendingCap,
                                   int joinDelayTicks, int joinListMax, String summaryText, int bossBarSeconds,
                                   Sound sound, int quietFromHour, int quietToHour, ZoneId zone,
                                   List<NotificationCategory> categories) {

    public static NotificationSettings from(dev.nexus.core.config.ConfigFile file) {
        String prefix = file.getString("prefix", "<gradient:#7F5AF0:#4F8CFF><bold>NOTICE</bold></gradient> <dark_gray>» ");
        Sound sound = Sound.ENTITY_EXPERIENCE_ORB_PICKUP;
        try {
            sound = (Sound) Sound.class.getField(file.getString("sound", "ENTITY_EXPERIENCE_ORB_PICKUP").toUpperCase(java.util.Locale.ROOT)).get(null);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // keep the default
        }
        ZoneId zone;
        try {
            zone = ZoneId.of(file.getString("quiet-hours.zone", "UTC"));
        } catch (RuntimeException e) {
            zone = ZoneId.of("UTC");
        }
        List<NotificationCategory> cats = new ArrayList<>();
        ConfigurationSection sec = file.getSection("categories");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection c = sec.getConfigurationSection(id);
                if (c == null) {
                    continue;
                }
                Set<Channel> channels = EnumSet.noneOf(Channel.class);
                for (String name : c.getStringList("channels")) {
                    Channel.parse(name).ifPresent(channels::add);
                }
                try {
                    cats.add(new NotificationCategory(id, c.getString("label", id), channels,
                            Priority.parse(c.getString("priority", "normal"), Priority.NORMAL),
                            c.getString("permission", null), c.getBoolean("forced", false)));
                } catch (IllegalArgumentException ignored) {
                    // a bad id in config: skipped, /nexus validate reports config problems
                }
            }
        }
        return new NotificationSettings(prefix, Math.max(1, file.getInt("rate-limit.max-per-minute", 8)),
                Math.max(0, file.getInt("coalesce-seconds", 10)), Math.max(10, file.getInt("inbox-size", 50)),
                Math.max(10, file.getInt("pending-cap", 100)), Math.max(0, file.getInt("join-delay-ticks", 60)),
                Math.max(1, file.getInt("join-list-max", 5)),
                file.getString("join-summary", "<gray>You have <white><count></white> new notifications. <click:run_command:/notifications><#4F8CFF>[Open inbox]</#4F8CFF></click>"),
                Math.max(1, file.getInt("boss-bar-seconds", 5)), sound,
                file.getInt("quiet-hours.from", -1), file.getInt("quiet-hours.to", -1), zone, List.copyOf(cats));
    }
}
