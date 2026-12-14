package dev.nexus.exploration;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.integration.MapMarkerService.Marker;
import dev.nexus.core.item.CustomItemProvider;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.exploration.command.ExploreCommands;
import dev.nexus.exploration.menu.CodexMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;

/** NexusExploration: codex, atlas, treasure maps and relics. Emits discovery events and pays nothing except codex page rewards. */
public class NexusExploration extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile codex;
    private ConfigFile relics;
    private ConfigFile menus;
    private MessageBundle messages;
    private ExplorationService service;
    private TreasureMaps maps;
    private ExploreListener listener;
    private BukkitTask checkTask;
    private BukkitTask secondTask;
    private BukkitTask shimmerTask;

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
        codex = nexus.configs().loadContent(this, "codex.yml");
        relics = nexus.configs().loadContent(this, "relics.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        ExplorationStore store;
        try {
            store = new ExplorationStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the exploration tables; disabling NexusExploration.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new ExplorationService(this, nexus, store, catalog(), ExplorationSettings.from(config));
        service.messages(messages);
        maps = new TreasureMaps(this, service);
        maps.reward(config.getSection("treasure.reward"));
        listener = new ExploreListener(this, service, maps);
        getServer().getPluginManager().registerEvents(listener, this);
        hookStructures();
        getServer().getServicesManager().register(ExplorationService.class, service, this, ServicePriority.Normal);
        nexus.customItems().register(new ExplorationItems());
        ExploreCommands.registerAll(this);
        registerPlaceholders();
        service.loadRelics().thenRun(() -> getServer().getScheduler().runTask(this, service::bindRelics))
                .exceptionally(t -> {
                    getLogger().log(Level.WARNING, "Could not load relics", t);
                    return null;
                });
        for (Player p : getServer().getOnlinePlayers()) {
            service.load(p);
        }
        long interval = service.settings().checkTicks();
        checkTask = getServer().getScheduler().runTaskTimer(this, listener::checkAll, interval, interval);
        secondTask = getServer().getScheduler().runTaskTimer(this, () -> maps.tick(messages), 20L, 20L);
        shimmerTask = getServer().getScheduler().runTaskTimer(this, listener::shimmer, 30L, 30L);
        registerMapMarkers();
        nexus.capabilities().provide("world.exploration", getName());
        nexus.adminSections().register(new AdminSection("exploration", getName(), "Exploration", "Codex, atlas and relics",
                Material.COMPASS, "nexusexploration.use", p -> new CodexMenu(this).open(p)));
        nexus.modules().register(this, "exploration", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("exploration_discoveries", String.valueOf(service.discoveriesMade()));
            out.put("exploration_treasures_found", String.valueOf(maps.found()));
        });
        getLogger().info("Loaded " + service.catalog().pages().size() + " codex pages and " + service.catalog().relics().size() + " relics.");
    }

    private Catalog catalog() {
        return Catalog.load(codex.getSection("pages"), relics.getSection("relics"), getLogger());
    }

    private void hookStructures() {
        if (!getServer().getPluginManager().isPluginEnabled("NexusStructures")) {
            return;
        }
        StructuresHook hook = new StructuresHook();
        if (hook.available()) {
            service.structures(hook);
            getServer().getPluginManager().registerEvents(new StructureEvents(service), this);
        }
    }

    private void registerMapMarkers() {
        nexus.maps().register(this, "nexus-relics", config.getString("bluemap.label", "Relics"), config.getBoolean("bluemap.default-hidden", true), () -> {
            List<Marker> out = new ArrayList<>();
            if (config.getBoolean("bluemap.enabled", true)) {
                for (var s : service.relics()) {
                    if (s.bound() && !s.claimed()) {
                        out.add(Marker.point("relic-" + s.def().id(), s.row().world(), "Relic", s.def().hint(), s.row().x(), s.row().y(), s.row().z()));
                    }
                }
            }
            return out;
        });
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("exploration", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            int found = service.codexFound(online.getUniqueId());
            int total = Math.max(1, service.codexTotal());
            return switch (params) {
                case "discovered" -> String.valueOf(service.discovered(online.getUniqueId()).size());
                case "codex_found" -> String.valueOf(found);
                case "codex_total" -> String.valueOf(service.codexTotal());
                case "codex_percent" -> String.valueOf(found * 100 / total);
                case "relics" -> String.valueOf(service.relics().stream().filter(r -> r.claimed() && online.getUniqueId().equals(r.row().claimedBy())).count());
                default -> null;
            };
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        for (BukkitTask t : new BukkitTask[]{checkTask, secondTask, shimmerTask}) {
            if (t != null) {
                t.cancel();
            }
        }
        HandlerList.unregisterAll(this);
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.customItems().unregister("exploration");
            nexus.capabilities().withdrawAll(getName());
            nexus.adminSections().unregisterAll(getName());
            nexus.placeholders().unregister("exploration");
            nexus.maps().unregisterAll(this);
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        codex.reload();
        relics.reload();
        menus.reload();
        messages.reload();
        service.update(catalog(), ExplorationSettings.from(config));
        maps.reward(config.getSection("treasure.reward"));
        service.bindRelics();
        nexus.commands().unregisterAll(this);
        ExploreCommands.registerAll(this);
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

    public ExplorationService service() {
        return service;
    }

    public TreasureMaps maps() {
        return maps;
    }

    /** Lets loot tables, crates and shops hand out {@code exploration:treasure} maps and {@code exploration:relic:<id>} copies. */
    private final class ExplorationItems implements CustomItemProvider {
        @Override
        public String namespace() {
            return "exploration";
        }

        @Override
        public boolean available() {
            return isEnabled();
        }

        @Override
        public ItemStack create(String id, int amount) {
            if (id.equals("treasure")) {
                return maps.randomMap();
            }
            if (id.startsWith("relic:")) {
                Catalog.RelicDef def = service.catalog().relic(id.substring(6));
                return def == null ? null : service.relicItem(def, "");
            }
            return null;
        }

        @Override
        public String identify(ItemStack item) {
            String relic = service.relicIdOf(item);
            if (relic != null) {
                return "relic:" + relic;
            }
            return maps.isMap(item) ? "treasure" : null;
        }

        @Override
        public Collection<String> ids() {
            List<String> out = new ArrayList<>();
            out.add("treasure");
            for (Catalog.RelicDef r : service.catalog().relics()) {
                out.add("relic:" + r.id());
            }
            return out;
        }
    }
}
