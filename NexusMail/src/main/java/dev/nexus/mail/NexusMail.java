package dev.nexus.mail;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.mail.command.MailCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusMail: offline mail with money and item attachments, a block list and a full GUI. Requires NexusCore and NexusMenus. */
public class NexusMail extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private MailService mail;
    private BukkitTask purgeTask;

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 9)) { // InventoryUtil slot helpers
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        MailRepository repository;
        try {
            repository = new MailRepository(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the mail tables; disabling NexusMail.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        mail = new MailService(this, nexus, repository, MailSettings.from(config), messages);
        getServer().getPluginManager().registerEvents(mail, this);
        for (Player online : getServer().getOnlinePlayers()) {
            mail.refresh(online.getUniqueId());
        }
        MailCommands.registerAll(this);
        nexus.placeholders().register("mail", (player, params) -> {
            if (player == null || !mail.isLoaded(player.getUniqueId())) {
                return null;
            }
            return switch (params) {
                case "unread" -> String.valueOf(mail.unread(player.getUniqueId()));
                case "total" -> String.valueOf(mail.inbox(player.getUniqueId()).size());
                case "unclaimed" -> String.valueOf(mail.unclaimed(player.getUniqueId()));
                case "limit" -> String.valueOf(mail.inboxLimit(player.getUniqueId()));
                default -> null;
            };
        });
        nexus.modules().register(this, "mail", this::reload);
        nexus.modules().statistics(this, out -> out.put("mail_cached", String.valueOf(mail.cachedMailCount())));
        schedulePurge();
    }

    private void schedulePurge() {
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        long ticks = mail.settings().purgeIntervalMinutes() * 60L * 20L;
        purgeTask = getServer().getScheduler().runTaskTimer(this, () -> mail.purge(), 200L, ticks);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("mail");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        mail.update(MailSettings.from(config), messages);
        nexus.commands().unregisterAll(this);
        MailCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        schedulePurge();
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    /** The mail service, also usable by other plugins ({@code sendSystem}). */
    public MailService mail() {
        return mail;
    }
}
