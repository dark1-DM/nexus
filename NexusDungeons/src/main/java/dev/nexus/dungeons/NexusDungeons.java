package dev.nexus.dungeons;

import dev.nexus.bosses.BossService;
import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.dungeons.command.DungeonCommands;
import dev.nexus.dungeons.menu.DungeonListMenu;
import dev.nexus.instances.InstanceManager;
import dev.nexus.loot.LootService;
import dev.nexus.loot.TableLoader;
import dev.nexus.mobs.MobService;
import dev.nexus.structures.StructureService;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.HandlerList;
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

/** NexusDungeons: dungeons assembled from NexusStructures rooms, run in NexusInstances worlds, with NexusBosses as the final fight. */
public class NexusDungeons extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile dungeonsFile;
    private ConfigFile lootFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private DungeonService service;
    private LootService loot;
    private StructureService structures;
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
        var instancesReg = getServer().getServicesManager().getRegistration(InstanceManager.class);
        var structuresReg = getServer().getServicesManager().getRegistration(StructureService.class);
        var bossesReg = getServer().getServicesManager().getRegistration(BossService.class);
        var mobsReg = getServer().getServicesManager().getRegistration(MobService.class);
        var lootReg = getServer().getServicesManager().getRegistration(LootService.class);
        if (instancesReg == null || structuresReg == null || bossesReg == null || mobsReg == null || lootReg == null) {
            getLogger().severe("A service of NexusInstances, NexusStructures, NexusBosses, NexusMobs or NexusLoot is missing, so " + getName() + " stays off.");
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        loot = lootReg.getProvider();
        structures = structuresReg.getProvider();
        config = nexus.configs().load(this, "config.yml");
        dungeonsFile = nexus.configs().loadContent(this, "dungeons.yml");
        lootFile = nexus.configs().loadContent(this, "loot.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        DungeonStore store;
        try {
            store = new DungeonStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the dungeon tables; disabling NexusDungeons.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            SampleRooms.writeMissing(structures.templates());
        } catch (java.io.IOException e) {
            getLogger().warning("Could not write the sample rooms: " + e.getMessage());
        }
        DungeonSettings settings = DungeonSettings.from(config);
        InstanceManager instances = instancesReg.getProvider();
        service = new DungeonService(this, nexus, store, instances, structures, bossesReg.getProvider(), mobsReg.getProvider(), loot, messages, settings,
                System::currentTimeMillis, new Random(), instances.settings().serverId());
        if (getServer().getPluginManager().getPlugin("NexusInstances") instanceof dev.nexus.instances.NexusInstances ni) {
            service.instanceTemplates(name -> ni.templates().containsKey(name.toLowerCase(java.util.Locale.ROOT)));
        }
        registerLootTables();
        service.update(settings, readDefinitions());
        try {
            int recovered = service.recover();
            if (recovered > 0) {
                getLogger().warning(recovered + " dungeon run(s) were interrupted by the last stop; their keys were returned.");
            }
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not check for interrupted runs: " + e.getMessage(), e);
        }
        if (getServer().getPluginManager().isPluginEnabled("NexusParty")) {
            var lookup = PartyLink.lookup(this);
            if (lookup != null) {
                service.partyLookup(lookup);
            }
        }
        getServer().getPluginManager().registerEvents(service, this);
        getServer().getServicesManager().register(DungeonService.class, service, this, ServicePriority.Normal);
        DungeonCommands.registerAll(this);
        startTasks();
        nexus.capabilities().provide("dungeons", getName());
        nexus.adminSections().register(new AdminSection("dungeons", getName(), "Dungeons", "Dungeons, runs and keys", Material.DEEPSLATE_BRICKS,
                "nexusdungeons.use", p -> new DungeonListMenu(this).open(p)));
        nexus.modules().register(this, "dungeons", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("dungeons_defined", String.valueOf(service.definitions().size()));
            out.put("runs_active", String.valueOf(service.runs().size()));
            out.put("runs_completed", String.valueOf(service.completedRuns()));
            out.put("runs_failed", String.valueOf(service.failedRuns()));
            out.put("runs_aborted", String.valueOf(service.abortedRuns()));
            out.put("keys_refunded", String.valueOf(service.refundedKeys()));
            out.put("rewards_given", String.valueOf(service.rewardsGiven()));
        });
        nexus.placeholders().register("dungeons", (player, params) -> {
            if (params.equalsIgnoreCase("runs")) {
                return String.valueOf(service.runs().size());
            }
            if (params.equalsIgnoreCase("in_run") && player != null) {
                return service.runOf(player.getUniqueId()).isPresent() ? "yes" : "no";
            }
            if (params.toLowerCase().startsWith("keys_") && player != null) {
                return String.valueOf(service.keys(player.getUniqueId(), params.substring(5)));
            }
            return null;
        });
        getLogger().info("Loaded " + service.definitions().size() + " dungeons.");
    }

    private void startTasks() {
        stopTasks();
        tasks.add(getServer().getScheduler().runTaskTimer(this, service::tick, 40L, service.settings().tickTicks()));
        tasks.add(getServer().getScheduler().runTaskTimer(this, service::expireChecks, 40L, 20L));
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
            if (loot.table(t.id()) == null && loot.registerTable(t)) {
                registeredTables.add(t.id());
            }
        }
    }

    private Map<String, DungeonDefinition> readDefinitions() {
        Map<String, DungeonDefinition> out = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        ConfigurationSection root = dungeonsFile.getSection("dungeons");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection sec = root.getConfigurationSection(key);
                if (sec == null) {
                    continue;
                }
                DungeonDefinition d = DungeonDefinition.from(key, sec, errors);
                if (d != null) {
                    out.put(d.id(), d);
                }
            }
        }
        errors.forEach(e -> getLogger().warning("dungeons.yml: " + e));
        for (DungeonDefinition d : out.values()) {
            service.problems(d).forEach(p -> getLogger().warning("dungeon " + d.id() + ": " + p));
        }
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
        dungeonsFile.reload();
        lootFile.reload();
        menus.reload();
        messages.reload();
        registerLootTables();
        service.update(DungeonSettings.from(config), readDefinitions());
        startTasks();
        nexus.commands().unregisterAll(this);
        DungeonCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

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

    public DungeonService service() {
        return service;
    }
}
