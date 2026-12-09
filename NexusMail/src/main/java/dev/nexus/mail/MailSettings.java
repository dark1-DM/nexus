package dev.nexus.mail;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** Values from config.yml, read once per reload. */
public record MailSettings(int maxMessageLength, int defaultInboxLimit, double postage, double postagePerItem,
                           boolean allowItems, boolean allowMoney, int maxItems, double maxMoney, int expireDays,
                           boolean returnToSender, int sendCooldownSeconds, boolean allowSelf, Set<Material> blockedMaterials,
                           int joinNoticeDelayTicks, String systemName, int purgeIntervalMinutes, boolean allowDeleteUnclaimed,
                           int sendAllExpireDays, int maxItemBytes) {

    public static MailSettings from(ConfigFile config) {
        Set<Material> blocked = EnumSet.noneOf(Material.class);
        for (String name : config.getStringList("attachments.blocked-materials")) {
            Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
            if (m != null) {
                blocked.add(m);
            }
        }
        return new MailSettings(
                Math.max(10, config.getInt("mail.max-message-length", 200)),
                Math.max(1, config.getInt("mail.inbox-limit", 50)),
                Math.max(0, config.getDouble("costs.postage", 0)),
                Math.max(0, config.getDouble("costs.postage-per-item", 0)),
                config.getBoolean("attachments.items", true),
                config.getBoolean("attachments.money", true),
                Math.max(1, Math.min(21, config.getInt("attachments.max-items", 9))),
                Math.max(0, config.getDouble("attachments.max-money", 0)),
                Math.max(0, config.getInt("mail.expire-days", 30)),
                config.getBoolean("mail.return-expired-attachments", true),
                Math.max(0, config.getInt("mail.send-cooldown-seconds", 5)),
                config.getBoolean("mail.allow-self", false),
                blocked,
                Math.max(0, config.getInt("mail.join-notice-delay-ticks", 60)),
                config.getString("mail.system-sender-name", "Server"),
                Math.max(1, config.getInt("mail.purge-interval-minutes", 10)),
                config.getBoolean("mail.allow-delete-unclaimed", false),
                Math.max(0, config.getInt("mail.sendall-expire-days", 14)),
                Math.max(1000, config.getInt("attachments.max-item-bytes", 40000)));
    }
}
