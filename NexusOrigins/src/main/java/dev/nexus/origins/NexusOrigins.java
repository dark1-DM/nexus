package dev.nexus.origins;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.origins.command.OriginCommands;
import dev.nexus.origins.menu.SelectMenu;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/** NexusOrigins: pick an origin with its own strengths, weaknesses, abilities, levels and recipes. */
public class NexusOrigins extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile originsFile;
    private ConfigFile recipesFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private OriginCatalog catalog;
    private OriginService origins;
    private OriginRecipes recipes;
    private OriginEditor editor;
    private final List<BukkitTask> timers = new ArrayList<>();
    private dev.nexus.core.util.StaggeredTask<java.util.UUID> autosave;

    @Override
    public void onEnable() {
        // Checked before any NexusCore class is touched: if NexusCore (or NexusMenus) failed to start, their classes
        // are gone and using them would only end in NoClassDefFoundError.
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 6)) { // needs per-player database ordering (NexusCore 2.0)
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        originsFile = nexus.configs().loadContent(this, "origins.yml");
        recipesFile = nexus.configs().loadContent(this, "recipes.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = OriginCatalog.load(originsFile, config, getLogger());
        try {
            origins = new OriginService(this, nexus, new OriginRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the origin tables; disabling NexusOrigins.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        recipes = new OriginRecipes(this);
        recipes.load(recipesFile);
        editor = new OriginEditor(this);
        getLogger().info("Loaded " + catalog.size() + " origins: " + String.join(", ", catalog.ids()) + " and "
                + recipes.ids().size() + " origin recipes.");
        getServer().getPluginManager().registerEvents(origins, this);
        getServer().getPluginManager().registerEvents(recipes, this);
        getServer().getServicesManager().register(OriginService.class, origins, this, ServicePriority.Normal);
        for (Player online : getServer().getOnlinePlayers()) {
            origins.load(online);
        }
        OriginCommands.registerAll(this);
        startTimers();
        registerPlaceholders();
        nexus.modules().register(this, "origins", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("origins", String.valueOf(catalog().size()));
        });
    }

    private void startTimers() {
        timers.forEach(BukkitTask::cancel);
        timers.clear();
        if (autosave != null) {
            autosave.cancel();
        }
        long check = Math.max(5, config.getLong("checks.interval-ticks", 20));
        timers.add(getServer().getScheduler().runTaskTimer(this, origins::tick, check, check));
        long saveTicks = Math.max(20, config.getLong("storage.save-every-seconds", 60) * 20);
        autosave = dev.nexus.core.util.StaggeredTask.start(this, saveTicks, 20L, 20L + dev.nexus.core.util.StaggeredTask.offset("origins", saveTicks), origins::loadedPlayers, origins::save);
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("origins", (player, params) -> {
            if (params.startsWith("members_")) {
                return String.valueOf(origins.onlineMembers(params.substring(8)));
            }
            if (player == null) {
                return null;
            }
            UUID uuid = player.getUniqueId();
            PlayerOrigin d = origins.data(uuid);
            Origin o = origins.origin(uuid);
            String none = messages.file().getString("placeholder.none", "none");
            if (params.startsWith("ability_") && params.endsWith("_cooldown")) {
                Player online = player.getPlayer();
                Origin.Ability a = o == null ? null : o.ability(params.substring(8, params.length() - 9));
                if (online == null || a == null) {
                    return "0";
                }
                return String.valueOf((origins.abilityCooldown(online, a) + 999) / 1000);
            }
            return switch (params) {
                case "name" -> o == null ? none : o.name();
                case "id" -> o == null ? "" : o.id();
                case "level" -> String.valueOf(d == null ? 1 : d.level());
                case "xp" -> d == null || o == null ? "0" : OriginService.format(d.current().xp);
                case "needed" -> o == null ? "-" : d.level() >= o.maxLevel() ? "-" : String.valueOf(o.xpFor(d.level()));
                case "progress" -> o == null ? "0" : origins.percent(o, d.current());
                case "max_level" -> o == null ? "-" : String.valueOf(o.maxLevel());
                case "switches" -> String.valueOf(d == null ? 0 : d.switches);
                default -> null;
            };
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        timers.forEach(BukkitTask::cancel);
        timers.clear();
        if (autosave != null) {
            autosave.cancel();
        }
        if (origins != null) {
            origins.saveAll();
            origins.shutdown();
        }
        if (recipes != null) {
            recipes.unload();
        }
        if (nexus != null) {
            getServer().getServicesManager().unregisterAll(this);
            nexus.placeholders().unregister("origins");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        originsFile.reload();
        recipesFile.reload();
        menus.reload();
        messages.reload();
        catalog = OriginCatalog.load(originsFile, config, getLogger());
        recipes.load(recipesFile);
        for (Player p : getServer().getOnlinePlayers()) {
            origins.apply(p);
        }
        startTimers();
        nexus.commands().unregisterAll(this);
        OriginCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** After an editor change: rebuilds the origins from origins.yml and re-applies them (menus stay open). */
    public void rebuildCatalog() {
        catalog = OriginCatalog.load(originsFile, config, getLogger());
        for (Player p : getServer().getOnlinePlayers()) {
            origins.apply(p);
        }
    }

    /** Opens the origin selection for a player who has none (used on join and after a reset). */
    public void openSelection(Player player) {
        if (player.isOnline() && origins.origin(player.getUniqueId()) == null && !catalog.all().isEmpty()) {
            new SelectMenu(this, player).open(player);
        }
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile originsFile() {
        return originsFile;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public OriginCatalog catalog() {
        return catalog;
    }

    public OriginService origins() {
        return origins;
    }

    public OriginRecipes recipes() {
        return recipes;
    }

    public OriginEditor editor() {
        return editor;
    }
}
