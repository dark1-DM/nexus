package dev.nexus.mobs;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.loot.LootService;
import dev.nexus.mobs.command.MobCommands;
import dev.nexus.mobs.menu.CatalogMenu;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Level;

/** NexusMobs: custom mobs with caps, spawn rules, spawners, a damage ledger and loot through NexusLoot. Requires NexusCore, NexusMenus and NexusLoot. */
public class NexusMobs extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private ConfigFile mobsFile;
    private MessageBundle messages;
    private MobStore store;
    private MobService service;
    private SpawnerManager spawners;
    private final MythicBridge mythic = new MythicBridge();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private List<String> lastProblems = List.of();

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
        mobsFile = nexus.configs().load(this, "mobs.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            store = new MobStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the mob tables; disabling NexusMobs.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new MobService(this, nexus, store, MobSettings.from(config), System::currentTimeMillis);
        var lootReg = getServer().getServicesManager().getRegistration(LootService.class);
        if (lootReg != null) {
            service.lootService(lootReg.getProvider());
        } else {
            getLogger().warning("NexusLoot offers no loot service, so mob drops are skipped.");
        }
        reloadDefinitions();
        spawners = new SpawnerManager(this, service, store, System::currentTimeMillis, new Random());
        try {
            spawners.load();
        } catch (SQLException e) {
            getLogger().log(Level.WARNING, "Could not load the spawners: " + e.getMessage());
        }
        getServer().getPluginManager().registerEvents(service, this);
        getServer().getServicesManager().register(MobService.class, service, this, ServicePriority.Normal);
        MobCommands.registerAll(this);
        nexus.capabilities().provide("mobs", getName());
        nexus.adminSections().register(new AdminSection("mobs", getName(), "Mobs", "Custom mob catalog",
                Material.ZOMBIE_HEAD, "nexusmobs.use", p -> new CatalogMenu(this).open(p)));
        nexus.modules().register(this, "mobs", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("mobs_alive", String.valueOf(service.alive()));
            out.put("mobs_definitions", String.valueOf(service.definitions().size()));
            out.put("mobs_spawners", String.valueOf(spawners.all().size()));
            out.put("mobs_kills_handled", String.valueOf(service.killsHandled()));
        });
        nexus.placeholders().register("mobs", (player, params) -> params.equalsIgnoreCase("alive") ? String.valueOf(service.alive())
                : params.toLowerCase().startsWith("alive_") ? String.valueOf(service.alive(params.substring(6).toLowerCase())) : null);
        for (var world : getServer().getWorlds()) {
            for (Entity e : world.getEntities()) {
                service.adopt(e);
            }
        }
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                store.purgeKills(System.currentTimeMillis() - service.settings().killRetentionDays() * 86_400_000L);
            } catch (SQLException e) {
                getLogger().log(Level.WARNING, "Could not purge old kills: " + e.getMessage());
            }
        });
        startTasks();
    }

    private void startTasks() {
        stopTasks();
        MobSettings s = service.settings();
        tasks.add(getServer().getScheduler().runTaskTimer(this, new ChaseTask(service, System::currentTimeMillis), 40L, s.chaseIntervalTicks()));
        tasks.add(getServer().getScheduler().runTaskTimer(this, new NaturalSpawns(service, new Random()), 100L, s.naturalIntervalSeconds() * 20L));
        tasks.add(getServer().getScheduler().runTaskTimer(this, spawners, 60L, s.spawnerTickSeconds() * 20L));
        tasks.add(getServer().getScheduler().runTaskTimer(this, () -> {
            service.prune();
            service.sweepOld();
        }, 600L, 600L));
    }

    private void stopTasks() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }

    /** Reads mobs.yml. Bad entries are skipped and listed in {@link #problems()}. */
    private void reloadDefinitions() {
        Map<String, MobDefinition> out = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        ConfigurationSection root = mobsFile.getSection("mobs");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection sec = root.getConfigurationSection(key);
                if (sec == null) {
                    continue;
                }
                MobDefinition d = MobDefinition.from(key, sec, errors);
                if (d != null) {
                    out.put(d.id(), d);
                }
            }
        }
        for (String e : errors) {
            getLogger().warning("mobs.yml: " + e);
        }
        lastProblems = List.copyOf(errors);
        service.update(MobSettings.from(config), out);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        stopTasks();
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.adminSections().unregisterAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        mobsFile.reload();
        messages.reload();
        reloadDefinitions();
        mythic.reset();
        nexus.commands().unregisterAll(this);
        MobCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        startTasks();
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

    public MobService mobs() {
        return service;
    }

    public SpawnerManager spawners() {
        return spawners;
    }

    public MythicBridge mythic() {
        return mythic;
    }

    public List<String> problems() {
        return lastProblems;
    }
}
