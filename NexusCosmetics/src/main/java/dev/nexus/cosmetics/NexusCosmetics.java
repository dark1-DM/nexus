package dev.nexus.cosmetics;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.cosmetics.command.CosmeticCommands;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusCosmetics: particle effects, trails, join/kill/victory effects and pets with menus, unlocks and previews. */
public class NexusCosmetics extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile cosmeticsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private CosmeticCatalog catalog;
    private CosmeticService cosmetics;
    private EffectEngine engine;
    private PetManager pets;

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
        cosmeticsFile = nexus.configs().loadContent(this, "cosmetics.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = CosmeticCatalog.load(cosmeticsFile, getLogger());
        try {
            cosmetics = new CosmeticService(this, nexus, new CosmeticRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the cosmetics table; disabling NexusCosmetics.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        engine = new EffectEngine(this);
        pets = new PetManager(this);
        getLogger().info("Loaded " + catalog.size() + " cosmetics.");
        var pm = getServer().getPluginManager();
        pm.registerEvents(cosmetics, this);
        pm.registerEvents(pets, this);
        if (pm.isPluginEnabled("NexusQuests")) {
            pm.registerEvents(new dev.nexus.cosmetics.hook.QuestHook(this), this);
        }
        if (pm.isPluginEnabled("NexusCrates")) {
            pm.registerEvents(new dev.nexus.cosmetics.hook.CrateHook(this), this);
        }
        getServer().getServicesManager().register(CosmeticService.class, cosmetics, this, ServicePriority.Normal);
        for (World world : getServer().getWorlds()) {
            pets.sweep(world.getEntities());
        }
        for (Player online : getServer().getOnlinePlayers()) {
            cosmetics.load(online, false);
        }
        engine.start();
        CosmeticCommands.registerAll(this);
        registerPlaceholders();
        nexus.modules().register(this, "cosmetics", this::reload);
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("cosmetics", (player, params) -> {
            if (params.equals("total")) {
                return String.valueOf(catalog.size());
            }
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            if (params.equals("owned")) {
                return String.valueOf(cosmetics.ownedCount(online));
            }
            if (params.equals("hidden")) {
                return cosmetics.hidesOthers(online) ? "yes" : "no";
            }
            boolean id = params.endsWith("_id");
            CosmeticType type = CosmeticType.parse(id ? params.substring(0, params.length() - 3) : params);
            if (type == null) {
                return null;
            }
            Cosmetic c = cosmetics.active(online, type);
            return c == null ? "" : id ? c.id() : c.name();
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (engine != null) {
            engine.stop();
        }
        if (pets != null) {
            pets.removeAll();
        }
        if (nexus != null) {
            getServer().getServicesManager().unregisterAll(this);
            nexus.placeholders().unregister("cosmetics");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        cosmeticsFile.reload();
        menus.reload();
        messages.reload();
        catalog = CosmeticCatalog.load(cosmeticsFile, getLogger());
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        pets.removeAll(); // respawned by the next engine update with the new settings
        engine.start();
        nexus.commands().unregisterAll(this);
        CosmeticCommands.registerAll(this);
    }

    /** Name with its rarity colour, as MiniMessage. */
    public String displayName(Cosmetic c) {
        return catalog.rarity(c.rarity()).color() + c.name();
    }

    public String typeName(CosmeticType type) {
        return messages.file().getString("types." + type.id(), type.id());
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile cosmeticsFile() {
        return cosmeticsFile;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public CosmeticCatalog catalog() {
        return catalog;
    }

    public CosmeticService cosmetics() {
        return cosmetics;
    }

    public EffectEngine engine() {
        return engine;
    }

    public PetManager pets() {
        return pets;
    }
}
