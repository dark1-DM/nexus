package dev.nexus.bosses;

import dev.nexus.bosses.command.BossCommands;
import dev.nexus.bosses.menu.BossListMenu;
import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.loot.LootService;
import dev.nexus.loot.TableLoader;
import dev.nexus.mobs.MobService;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.RegisteredServiceProvider;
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

/** NexusBosses: multi-phase bosses on top of NexusMobs and NexusLoot. Requires NexusCore, NexusMenus, NexusMobs and NexusLoot. */
public class NexusBosses extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile bossesFile;
    private ConfigFile lootFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private BossService service;
    private LootService loot;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final List<String> registeredTables = new ArrayList<>();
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
        RegisteredServiceProvider<MobService> mobReg = getServer().getServicesManager().getRegistration(MobService.class);
        RegisteredServiceProvider<LootService> lootReg = getServer().getServicesManager().getRegistration(LootService.class);
        if (mobReg == null || lootReg == null) {
            getLogger().severe("NexusMobs or NexusLoot offers no service, so " + getName() + " stays off.");
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        loot = lootReg.getProvider();
        config = nexus.configs().load(this, "config.yml");
        bossesFile = nexus.configs().loadContent(this, "bosses.yml");
        lootFile = nexus.configs().loadContent(this, "loot.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        BossStore store;
        try {
            store = new BossStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the boss tables; disabling NexusBosses.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        BossSettings settings = BossSettings.from(config);
        service = new BossService(this, nexus, store, mobReg.getProvider(), loot, messages, settings, System::currentTimeMillis, new Random());
        registerLootTables();
        service.update(settings, readDefinitions());
        try {
            service.load();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the boss state; disabling NexusBosses.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        hooks();
        getServer().getPluginManager().registerEvents(service, this);
        getServer().getServicesManager().register(BossService.class, service, this, ServicePriority.Normal);
        BossCommands.registerAll(this);
        startTasks();
        nexus.capabilities().provide("bosses", getName());
        nexus.adminSections().register(new AdminSection("bosses", getName(), "Bosses", "Boss overview and rankings", Material.WITHER_SKELETON_SKULL,
                "nexusbosses.use", p -> new BossListMenu(this).open(p)));
        nexus.modules().register(this, "bosses", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("bosses_defined", String.valueOf(service.definitions().size()));
            out.put("bosses_alive", String.valueOf(service.fights().size()));
            out.put("boss_kills_handled", String.valueOf(service.killsHandled()));
            out.put("boss_rewards_given", String.valueOf(service.rewardsGiven()));
            out.put("boss_players_refused", String.valueOf(service.refusedForLeeching()));
        });
        nexus.placeholders().register("bosses", (player, params) -> {
            if (params.equalsIgnoreCase("alive")) {
                return String.valueOf(service.fights().size());
            }
            if (params.toLowerCase().startsWith("alive_")) {
                return service.fight(params.substring(6).toLowerCase()).isPresent() ? "yes" : "no";
            }
            return null;
        });
        getLogger().info("Loaded " + service.definitions().size() + " bosses.");
    }

    private void hooks() {
        NotificationsHook notifications = null;
        if (getServer().getPluginManager().isPluginEnabled("NexusNotifications")) {
            notifications = NotificationsHook.create(this, service.settings().notificationsCategory());
        }
        DiscordHook discord = getServer().getPluginManager().isPluginEnabled("NexusDiscord")
                ? DiscordHook.create(this, service.settings().discordChannel()) : null;
        service.announcer(new PluginAnnouncer(messages, service.settings().broadcastSpawn(), service.settings().broadcastKill(),
                service.settings().announceTop(), notifications, discord));
        if (getServer().getPluginManager().isPluginEnabled("NexusParty")) {
            var lookup = PartyHook.lookup(this);
            if (lookup != null) {
                service.partyLookup(lookup);
            }
        }
        if (getServer().getPluginManager().isPluginEnabled("NexusEvents")) {
            EventHook hook = new EventHook(service);
            getServer().getPluginManager().registerEvents(hook, this);
            getServer().getServicesManager().register(dev.nexus.events.BossSpawner.class, hook, this, ServicePriority.Normal);
        }
    }

    private void startTasks() {
        stopTasks();
        BossSettings s = service.settings();
        tasks.add(getServer().getScheduler().runTaskTimer(this, service::tick, 40L, s.tickTicks()));
        tasks.add(getServer().getScheduler().runTaskTimer(this, service::respawnTick, 60L, s.respawnCheckSeconds() * 20L));
        tasks.add(getServer().getScheduler().runTaskTimer(this, service::reconcile, 200L, s.reconcileSeconds() * 20L));
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                service.store().purge(System.currentTimeMillis() - s.keepKillsDays() * 86_400_000L);
            } catch (SQLException e) {
                getLogger().log(Level.WARNING, "Could not purge old kills: " + e.getMessage());
            }
        });
    }

    private void stopTasks() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }

    private void registerLootTables() {
        registeredTables.forEach(loot::unregisterTable);
        registeredTables.clear();
        Map<String, dev.nexus.loot.LootTable> tables = TableLoader.load(lootFile.getSection("tables"), getLogger());
        for (var t : tables.values()) {
            // a table with the same id in NexusLoot's own tables.yml wins, so servers can replace the samples
            if (loot.table(t.id()) == null && loot.registerTable(t)) {
                registeredTables.add(t.id());
            }
        }
    }

    private Map<String, BossDefinition> readDefinitions() {
        Map<String, BossDefinition> out = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        ConfigurationSection root = bossesFile.getSection("bosses");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection sec = root.getConfigurationSection(key);
                if (sec == null) {
                    continue;
                }
                BossDefinition d = BossDefinition.from(key, sec, errors);
                if (d != null) {
                    out.put(d.id(), d);
                }
            }
        }
        errors.forEach(e -> getLogger().warning("bosses.yml: " + e));
        lastProblems = List.copyOf(errors);
        return out;
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        stopTasks();
        if (service != null) {
            service.shutdown();
        }
        HandlerList.unregisterAll(this);
        getServer().getServicesManager().unregisterAll(this);
        if (loot != null) {
            registeredTables.forEach(loot::unregisterTable);
        }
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
        bossesFile.reload();
        lootFile.reload();
        menus.reload();
        messages.reload();
        registerLootTables();
        service.update(BossSettings.from(config), readDefinitions());
        startTasks();
        nexus.commands().unregisterAll(this);
        BossCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** Problems found the last time bosses.yml was read. */
    public List<String> problems() {
        return lastProblems;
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

    public BossService service() {
        return service;
    }
}
