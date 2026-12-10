package dev.nexus.loot;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.loot.command.LootCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusLoot: weighted loot tables with conditions, luck, pity and group distribution. */
public class NexusLoot extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile tables;
    private ConfigFile menus;
    private MessageBundle messages;
    private LootService loot;
    private PityStore pity;
    private BukkitTask flushTask;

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
        tables = nexus.configs().load(this, "tables.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            pity = new PityStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the loot tables; disabling NexusLoot.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        loot = new LootService(this, nexus, pity, LootSettings.from(config), null);
        loot.update(LootSettings.from(config), TableLoader.load(tables.getSection("tables"), getLogger()));
        if (getServer().getPluginManager().isPluginEnabled("NexusSeasons")) {
            loot.seasonLookup(SeasonBridge.lookup(this));
        }
        getServer().getPluginManager().registerEvents(loot, this);
        getServer().getServicesManager().register(LootService.class, loot, this, ServicePriority.Normal);
        for (var p : getServer().getOnlinePlayers()) {
            getServer().getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    pity.load(p.getUniqueId());
                } catch (SQLException e) {
                    getLogger().warning("Could not load loot pity of " + p.getName() + ": " + e.getMessage());
                }
            });
        }
        LootCommands.registerAll(this);
        nexus.capabilities().provide("loot.roll", getName());
        nexus.modules().register(this, "loot", this::reload);
        nexus.modules().statistics(this, out -> out.put("loot_tables", String.valueOf(loot.tableIds().size())));
        flushTask = getServer().getScheduler().runTaskTimerAsynchronously(this, pity::flushAll, 600L, 600L);
        getServer().getScheduler().runTaskTimerAsynchronously(this, () -> pity.purgeAudit(System.currentTimeMillis() - 7 * 86_400_000L), 1200L, 20L * 3600);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (flushTask != null) {
            flushTask.cancel();
        }
        if (pity != null) {
            pity.flushAll();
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
        tables.reload();
        menus.reload();
        messages.reload();
        loot.update(LootSettings.from(config), TableLoader.load(tables.getSection("tables"), getLogger()));
        nexus.commands().unregisterAll(this);
        LootCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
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

    public LootService loot() {
        return loot;
    }
}
