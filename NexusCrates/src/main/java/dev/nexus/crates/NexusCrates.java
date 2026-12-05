package dev.nexus.crates;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.crates.command.CrateCommands;
import dev.nexus.crates.listener.CrateListener;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusCrates: crates with weighted prizes, physical and virtual keys, opening animations and previews. */
public class NexusCrates extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile cratesFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private CrateCatalog catalog;
    private CrateService crates;
    private Holograms holograms;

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
        cratesFile = nexus.configs().loadContent(this, "crates.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = new CrateCatalog(cratesFile, getLogger());
        try {
            OpeningLog log = new OpeningLog(nexus.database()); // runs the migrations, so before KeyRepository
            crates = new CrateService(this, nexus, new KeyRepository(nexus.database()), log);
            crates.progress(new ProgressRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the crate tables; disabling NexusCrates.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Loaded " + catalog.all().size() + " crates.");
        if (getServer().getPluginManager().getPlugin("ExcellentCrates") != null) {
            getLogger().info("ExcellentCrates is installed too. Both work side by side: Nexus keys only open Nexus crates."
                    + " If /crate is taken, use /ncrate or /nexuscrates:crate.");
        }
        getServer().getPluginManager().registerEvents(new CrateListener(this), this);
        for (Player online : getServer().getOnlinePlayers()) {
            crates.load(online.getUniqueId());
            crates.recover(online);
        }
        // Delete old delivered openings once a day (statistics cover the kept period).
        getServer().getScheduler().runTaskTimer(this, () -> {
            int days = config.getInt("statistics.keep-days", 365);
            if (days > 0) {
                crates.log().purge(System.currentTimeMillis() - days * 86_400_000L)
                        .exceptionally(e -> {
                            getLogger().warning("Could not delete old crate openings: " + e.getMessage());
                            return 0;
                        });
            }
        }, 20L * 60, 20L * 60 * 60 * 24);
        holograms = new Holograms(this);
        getServer().getPluginManager().registerEvents(holograms, this);
        // Worlds may load after us; spawn holograms once the server is running.
        getServer().getScheduler().runTask(this, holograms::respawnAll);
        CrateCommands.registerAll(this);
        nexus.placeholders().register("crates", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null || !params.startsWith("keys_")) {
                return null;
            }
            Crate crate = catalog.get(params.substring("keys_".length()));
            if (crate == null) {
                return null;
            }
            return String.valueOf(crates.virtualKeys(online.getUniqueId(), crate.id()) + crates.physicalKeys(online, crate));
        });
        nexus.modules().register(this, "crates", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("crates", String.valueOf(catalog().all().size()));
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus != null) {
            // Closing menus finishes running animations, so nobody loses a prize on shutdown.
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
            nexus.placeholders().unregister("crates");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
        }
        if (holograms != null) {
            holograms.removeAll();
        }
    }

    public void reload() {
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        config.reload();
        cratesFile.reload();
        menus.reload();
        messages.reload();
        catalog.load();
        nexus.commands().unregisterAll(this);
        CrateCommands.registerAll(this);
        holograms.respawnAll();
    }

    /** Opens a crate away from its block (menu / command), if config allows it. */
    public void openFromMenu(Player player, Crate crate) {
        if (!config.getBoolean("opening.allow-from-menu", true)) {
            messages.send(player, "open.at-block", crates.placeholders(crate));
            return;
        }
        crates.report(player, crate, crates.open(player, crate, null), null);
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

    public CrateCatalog catalog() {
        return catalog;
    }

    public CrateService crates() {
        return crates;
    }

    public Holograms holograms() {
        return holograms;
    }
}
