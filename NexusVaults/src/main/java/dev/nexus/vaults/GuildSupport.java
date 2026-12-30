package dev.nexus.vaults;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildAction;
import dev.nexus.guilds.GuildService;
import dev.nexus.guilds.GuildVaultAccess;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.guilds.event.GuildDisbandedEvent;
import dev.nexus.guilds.event.GuildMemberLeftEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.ServicePriority;

import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Level;

/** Guild vaults. This class is only loaded when NexusGuilds is running. */
final class GuildSupport implements Listener, GuildVaultAccess {

    private final NexusVaults plugin;

    GuildSupport(NexusVaults plugin) {
        this.plugin = plugin;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getServicesManager().register(GuildVaultAccess.class, this, plugin, ServicePriority.Normal);
    }

    private static GuildService guilds() {
        return ((NexusGuilds) org.bukkit.Bukkit.getPluginManager().getPlugin("NexusGuilds")).guilds();
    }

    static String owner(Guild guild) {
        return "g:" + guild.id();
    }

    boolean member(Player player, String owner) {
        return guilds().guildOf(player.getUniqueId()).map(g -> owner(g).equals(owner)).orElse(false);
    }

    private boolean may(Player player, String owner, GuildAction action) {
        return guilds().guildOf(player.getUniqueId()).map(g -> owner(g).equals(owner) && guilds().can(g, player.getUniqueId(), action)).orElse(false);
    }

    @Override
    public void open(Player player, int page) {
        if (!plugin.settings().getBoolean("guild.enabled", true)) {
            plugin.messages().send(player, "error.guild-off");
            return;
        }
        Guild guild = guilds().guildOf(player.getUniqueId()).orElse(null);
        if (guild == null) {
            plugin.messages().send(player, "error.no-guild");
            return;
        }
        if (page < 1 || page > Math.max(1, plugin.settings().getInt("guild.pages", 2))) {
            plugin.messages().send(player, "error.no-page");
            return;
        }
        String owner = owner(guild);
        plugin.service().open(player, owner, page, plugin.messages().get("title.guild", Placeholders.of("page", String.valueOf(page)), player),
                () -> may(player, owner, GuildAction.VAULT_PUT), () -> may(player, owner, GuildAction.VAULT_TAKE));
    }

    /** The owner key of the guild a player is in, or null. */
    String ownerOf(Player player) {
        return guilds().guildOf(player.getUniqueId()).map(GuildSupport::owner).orElse(null);
    }

    String nameOf(Player player) {
        return guilds().guildOf(player.getUniqueId()).map(Guild::name).orElse("");
    }

    /** The owner key of a guild by name, or null. */
    String ownerByName(String name) {
        return guilds().byName(name).map(GuildSupport::owner).orElse(null);
    }

    @EventHandler
    public void onLeft(GuildMemberLeftEvent e) {
        plugin.service().close(owner(e.guild()), e.player());
    }

    @EventHandler
    public void onDisbanded(GuildDisbandedEvent e) {
        var written = plugin.service().retire(owner(e.guild()));
        UUID leader = e.guild().leader() == null ? null : e.guild().leader().id();
        if (leader == null) {
            return; // the pages stay where they are for staff
        }
        String from = owner(e.guild());
        written.whenComplete((v, error) -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                if (plugin.service().store().pagesWithItems(from).isEmpty()) {
                    return;
                }
                plugin.service().store().toRecovery(from, "r:" + leader);
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player online = plugin.getServer().getPlayer(leader);
                    if (online != null) {
                        plugin.messages().send(online, "info.recovery-ready");
                    }
                });
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.SEVERE, "Could not move the vault of a disbanded guild (" + from + "); its items are still stored", ex);
            }
        }));
    }
}
