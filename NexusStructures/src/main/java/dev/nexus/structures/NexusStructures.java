package dev.nexus.structures;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.integration.MapMarkerService.Marker;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.structures.command.StructureCommands;
import dev.nexus.structures.hook.ClaimsHook;
import dev.nexus.structures.hook.LootHook;
import dev.nexus.structures.generator.GeneratorService;
import dev.nexus.structures.hook.MobsHook;
import dev.nexus.structures.menu.GeneratorMenu;
import dev.nexus.structures.menu.TemplateBrowser;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** NexusStructures: templates, the placement engine with its crash journal, natural ruins and camps, points of interest. */
public class NexusStructures extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private ConfigFile lootFile;
    private MessageBundle messages;
    private StructureStore store;
    private StructureService service;
    private TemplateLibrary library;
    private Recorder recorder;
    private NaturalGenerator natural;
    private GeneratorService generators;
    private LootHook lootHook;
    private BukkitTask regenTask;
    private final Map<UUID, Location2> corners = new ConcurrentHashMap<>();
    private final List<String> lootTables = new ArrayList<>();

    /** The two selected corners of one player. */
    public static final class Location2 {
        public org.bukkit.Location first;
        public org.bukkit.Location second;
    }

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
        lootFile = nexus.configs().loadContent(this, "loot.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            store = new StructureStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the structure tables; disabling NexusStructures.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        library = new TemplateLibrary(new File(getDataFolder(), "templates"), getLogger());
        StructureSettings settings = StructureSettings.from(config);
        service = new StructureService(this, nexus, store, library, settings);
        loadTemplates(settings);
        hookIn();
        recorder = new Recorder(this, service);
        natural = new NaturalGenerator(this, service);
        generators = new GeneratorService(this);
        getServer().getPluginManager().registerEvents(natural, this);
        getServer().getServicesManager().register(StructureService.class, service, this, ServicePriority.Normal);
        getServer().getServicesManager().register(GeneratorService.class, generators, this, ServicePriority.Normal);
        StructureCommands.registerAll(this);
        service.start().exceptionally(t -> {
            getLogger().log(Level.SEVERE, "Could not load the placement records", t);
            return 0;
        });
        long ticks = settings.regenCheckTicks();
        regenTask = getServer().getScheduler().runTaskTimer(this, service::regenTick, ticks, ticks);
        registerMapMarkers();
        registerPlaceholders();
        nexus.capabilities().provide("world.structures", getName());
        nexus.adminSections().register(new AdminSection("structures", getName(), "Structures", "Templates and placed structures",
                Material.STRUCTURE_BLOCK, "nexusstructures.use", p -> new TemplateBrowser(this).open(p)));
        nexus.adminSections().register(new AdminSection("generators", getName(), "Building generators", "Houses, towers and walls from a few settings",
                Material.CRAFTING_TABLE, GeneratorService.PERMISSION, p -> new GeneratorMenu(this, null).open(p)));
        nexus.modules().register(this, "structures", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("structures_standing", String.valueOf(service.placements().size()));
            out.put("structures_templates", String.valueOf(library.size()));
            out.put("structures_blocks_placed", String.valueOf(service.blocksPlaced()));
            out.put("structures_natural_placed", String.valueOf(natural.placed()));
            out.put("structures_generated", String.valueOf(generators.generated()));
        });
        getLogger().info("Loaded " + library.size() + " templates.");
    }

    private void loadTemplates(StructureSettings settings) {
        File dir = library.folder();
        File[] existing = dir.listFiles((d, n) -> n.endsWith(".nxs"));
        if ((existing == null || existing.length == 0) && config.getBoolean("samples.generate", true)) {
            try {
                SampleTemplates.writeAll(library);
            } catch (IOException e) {
                getLogger().warning("Could not write the sample templates: " + e.getMessage());
            }
        }
        library.reload(settings.maxVolume());
        for (TemplateLibrary.Loaded l : library.all()) {
            store.saveTemplate(new StructureStore.TemplateRow(l.id(), l.meta().name(), l.template().sizeX(), l.template().sizeY(),
                    l.template().sizeZ(), l.template().solidCount(), l.hash(), "", l.file().lastModified()));
        }
    }

    private void hookIn() {
        LootHook loot = null;
        MobsHook mobs = null;
        ClaimsHook claims = null;
        var pm = getServer().getPluginManager();
        if (pm.isPluginEnabled("NexusLoot")) {
            loot = new LootHook();
            if (loot.available()) {
                registerLootTables(loot);
            } else {
                loot = null;
            }
        }
        if (pm.isPluginEnabled("NexusMobs")) {
            mobs = new MobsHook();
            if (!mobs.available()) {
                mobs = null;
            }
        }
        if (pm.isPluginEnabled("NexusClaims")) {
            claims = new ClaimsHook();
            if (!claims.available()) {
                claims = null;
            }
        }
        lootHook = loot;
        service.hooks(loot, mobs, claims);
    }

    private void registerLootTables(LootHook loot) {
        for (String id : lootTables) {
            loot.service().unregisterTable(id);
        }
        lootTables.clear();
        var section = lootFile.getSection("tables");
        if (section == null) {
            return;
        }
        var tables = dev.nexus.loot.TableLoader.load(section, getLogger());
        for (var table : tables.values()) {
            if (loot.service().registerTable(table)) {
                lootTables.add(table.id());
            }
        }
    }

    private void registerMapMarkers() {
        nexus.maps().register(this, "nexus-structures", config.getString("bluemap.label", "Structures"),
                config.getBoolean("bluemap.default-hidden", true), () -> {
                    List<Marker> out = new ArrayList<>();
                    if (!config.getBoolean("bluemap.enabled", true)) {
                        return out;
                    }
                    for (Poi p : service.allPois()) {
                        if (!p.hidden() && p.id().isEmpty()) {
                            out.add(Marker.point("structure-" + p.placementId(), p.world(), p.name(), p.templateId(), p.x(), p.y(), p.z()));
                        }
                    }
                    return out;
                });
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("structures", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            return switch (params) {
                case "templates" -> String.valueOf(library.size());
                case "standing" -> String.valueOf(service.placements().size());
                case "near" -> online == null ? null : String.valueOf(service.poiNear(online.getLocation(), 128).size());
                case "nearest" -> {
                    if (online == null) {
                        yield null;
                    }
                    var near = service.poiNear(online.getLocation(), 512);
                    yield near.isEmpty() ? "" : near.get(0).name();
                }
                default -> null;
            };
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (regenTask != null) {
            regenTask.cancel();
        }
        HandlerList.unregisterAll(this);
        if (service != null) {
            service.shutdown();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (lootHook != null) {
            for (String id : lootTables) {
                lootHook.service().unregisterTable(id);
            }
        }
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.adminSections().unregisterAll(getName());
            nexus.placeholders().unregister("structures");
            nexus.maps().unregisterAll(this);
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        lootFile.reload();
        messages.reload();
        StructureSettings settings = StructureSettings.from(config);
        service.update(settings);
        library.reload(settings.maxVolume());
        if (lootHook != null) {
            registerLootTables(lootHook);
        }
        nexus.commands().unregisterAll(this);
        StructureCommands.registerAll(this);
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

    public StructureService service() {
        return service;
    }

    public Recorder recorder() {
        return recorder;
    }

    public GeneratorService generators() {
        return generators;
    }

    public NaturalGenerator natural() {
        return natural;
    }

    public Location2 corners(UUID player) {
        return corners.computeIfAbsent(player, k -> new Location2());
    }
}
