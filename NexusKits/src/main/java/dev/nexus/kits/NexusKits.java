package dev.nexus.kits;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.kits.command.KitCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusKits: kits with cooldowns, prices, permissions, previews and a GUI. Requires NexusCore. */
public class NexusKits extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile kitsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private KitCatalog catalog;
    private KitService kits;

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
        kitsFile = nexus.configs().loadContent(this, "kits.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = new KitCatalog(kitsFile, getLogger(), zone());
        try {
            kits = new KitService(this, nexus, new KitRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the kit table; disabling NexusKits.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Loaded " + catalog.all().size() + " kits.");
        getServer().getPluginManager().registerEvents(kits, this);
        getServer().getPluginManager().registerEvents(new dev.nexus.kits.editor.KitItemsEditor.EditorListener(this), this);
        for (Player online : getServer().getOnlinePlayers()) {
            kits.load(online.getUniqueId());
        }
        KitCommands.registerAll(this);
        nexus.placeholders().register("kits", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            if (params.equals("available")) {
                return String.valueOf(catalog.all().stream()
                        .filter(k -> kits.status(online, k) == KitService.Status.AVAILABLE).count());
            }
            if (params.startsWith("cooldown_")) {
                Kit kit = catalog.get(params.substring("cooldown_".length()));
                if (kit == null) {
                    return null;
                }
                long ms = kits.remaining(online, kit);
                return ms <= 0 ? messages.file().getString("format.ready", "ready") : nexus.time().formatMillis(ms);
            }
            return null;
        });
        nexus.modules().register(this, "kits", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("kits", String.valueOf(catalog().all().size()));
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        // Save any kit item chests that are still open. The close event isn't delivered to a plugin that is being
        // disabled (Bukkit skips listeners of disabled plugins), so save directly first, then close (Stage 5 fix).
        dev.nexus.kits.editor.KitItemsEditor.saveAllOpen(this);
        if (kits != null) {
            kits.awaitPending(config.getLong("shutdown.await-writes-ms", 5000));
        }
        if (nexus != null) {
            nexus.placeholders().unregister("kits");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        dev.nexus.kits.editor.KitItemsEditor.saveAllOpen(this); // reloading kits.yml would drop unsaved chest edits
        config.reload();
        kitsFile.reload();
        menus.reload();
        messages.reload();
        catalog.zone(zone());
        catalog.load();
        nexus.commands().unregisterAll(this);
        KitCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** kits.time-zone from config.yml ("server" or empty = the server's zone). */
    private java.time.ZoneId zone() {
        String id = config.getString("kits.time-zone", "server");
        if (id == null || id.isBlank() || id.equalsIgnoreCase("server")) {
            return java.time.ZoneId.systemDefault();
        }
        try {
            return java.time.ZoneId.of(id);
        } catch (java.time.DateTimeException e) {
            getLogger().warning("Unknown kits.time-zone '" + id + "', using the server's time zone.");
            return java.time.ZoneId.systemDefault();
        }
    }

    /** A chat-prompt text from messages.yml with {@code <prefix>} and {@code <player>} filled in. */
    public String promptText(String key, Player player) {
        return messages.text(key, "", player)
                .replace("<player>", dev.nexus.core.message.TextFormatter.escape(player.getName()));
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

    public KitCatalog catalog() {
        return catalog;
    }

    public KitService kits() {
        return kits;
    }
}
