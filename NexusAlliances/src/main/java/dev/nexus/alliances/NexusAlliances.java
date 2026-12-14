package dev.nexus.alliances;

import dev.nexus.alliances.command.AllianceCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Level;

/** NexusAlliances: alliances, wars and truces between guilds, towns and any other organisation that registers a provider. */
public class NexusAlliances extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private AllianceService service;
    private BukkitTask ticker;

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
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            service = new AllianceService(new AllianceStore(nexus.database()), settings());
            service.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not load the alliance tables; disabling NexusAlliances.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service.notifier(this::notice);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(AllianceService.class, service, this, ServicePriority.Normal);
        // Guilds first; Towns registers itself through the AllianceService when it starts (it may start later).
        if (getServer().getPluginManager().isPluginEnabled("NexusGuilds")) {
            registerGuilds();
        }
        AllianceCommands.registerAll(this);
        nexus.capabilities().provide("alliances.diplomacy", getName());
        nexus.modules().register(this, "alliances", this::reload);
        ticker = getServer().getScheduler().runTaskTimer(this, service::tick, 1200L, 1200L);
    }

    private void registerGuilds() {
        var guildsPlugin = (dev.nexus.guilds.NexusGuilds) getServer().getPluginManager().getPlugin("NexusGuilds");
        var provider = new GuildOrgProvider(guildsPlugin.guilds(), service);
        service.registerProvider(provider);
        getServer().getPluginManager().registerEvents(provider, this);
    }

    private AllianceService.Settings settings() {
        return new AllianceService.Settings(config.getInt("max-allies", 3), config.getLong("request-expire-hours", 48) * 3_600_000L,
                config.getLong("truce-hours", 24) * 3_600_000L, config.getLong("min-war-minutes", 10) * 60_000L,
                config.getBoolean("protect-allies", true));
    }

    /** Tells every online member of the organisation. {@code text} is "message.key|other organisation". */
    private void notice(Org org, String text) {
        int bar = text.indexOf('|');
        String key = bar < 0 ? text : text.substring(0, bar);
        String other = bar < 0 ? "" : text.substring(bar + 1);
        OrgProvider provider = null;
        for (OrgProvider p : service.providers()) {
            if (p.kind().equals(org.kind())) {
                provider = p;
            }
        }
        if (provider == null) {
            return;
        }
        for (UUID id : provider.members(org)) {
            Player p = getServer().getPlayer(id);
            if (p != null) {
                messages.send(p, key, Placeholders.of("other", other));
            }
        }
    }

    /** Allies cannot hurt each other (including with arrows) while protect-allies is on. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!service.settings().protectAllies() || !(e.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = e.getDamager() instanceof Player p ? p
                : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p ? p : null;
        if (attacker != null && !attacker.equals(victim) && service.allied(attacker.getUniqueId(), victim.getUniqueId())) {
            e.setCancelled(true);
            messages.send(attacker, "error.ally-protected");
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        service.update(settings());
        nexus.commands().unregisterAll(this);
        AllianceCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public AllianceService service() {
        return service;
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
}
