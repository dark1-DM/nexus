package dev.nexus.core;

import dev.nexus.core.api.ModuleRegistry;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandService;
import dev.nexus.core.command.CoreCommand;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.util.SoundService;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.config.ConfigService;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseSettings;
import dev.nexus.core.economy.EconomyService;
import dev.nexus.core.event.NexusReloadEvent;
import dev.nexus.core.input.ChatInputService;
import dev.nexus.core.integration.IntegrationService;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.MessageService;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.placeholder.PlaceholderService;
import dev.nexus.core.player.NexusPlayer;
import dev.nexus.core.player.PlayerDataService;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportService;
import dev.nexus.core.util.CooldownService;
import dev.nexus.core.util.NexusLogger;
import dev.nexus.core.util.TimeFormatter;
import dev.nexus.core.audit.AuditLog;
import dev.nexus.core.progress.PlacedBlockTracker;
import dev.nexus.core.progress.ProgressListener;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.version.VersionService;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;

/**
 * NexusCore plugin: owns the shared services and exposes them through {@link NexusAPI}.
 */
public class NexusCore extends JavaPlugin implements NexusAPI, Listener {

    private NexusLogger logger;
    private ConfigService configs;
    private ConfigFile config;
    private SoundService sounds;
    private CommandService commands;
    private MessageService messageService;
    private MessageBundle messages;
    private IntegrationService integrations;
    private dev.nexus.core.integration.MapMarkerService maps;
    private DatabaseService database;
    private dev.nexus.core.database.BackupService backups;
    private PlayerDataService players;
    private PermissionService permissions;
    private EconomyService economy;
    private PlaceholderService placeholders;
    private TeleportService teleports;
    private CooldownService cooldowns;
    private ChatInputService chatInput;
    private NexusCommand coreCommand;
    private TimeFormatter time;
    private ModuleRegistry modules;
    private ConfigFile integrationsConfig;
    private VersionService versions;
    private AuditLog audit;
    private final dev.nexus.core.region.RegionService regions = new dev.nexus.core.region.RegionService(java.util.logging.Logger.getLogger("NexusCore"));
    private PlacedBlockTracker placedBlocks;
    private dev.nexus.core.ledger.Ledgers ledger;
    private dev.nexus.core.ledger.MoneyJournal journal;
    private dev.nexus.core.once.OnceGuard once;
    private final dev.nexus.core.flag.FlagRegistry flags = new dev.nexus.core.flag.FlagRegistry();
    private final dev.nexus.core.admin.AdminSectionRegistry adminSections = new dev.nexus.core.admin.AdminSectionRegistry();
    private final dev.nexus.core.capability.CapabilityService capabilities = new dev.nexus.core.capability.CapabilityService();
    private dev.nexus.core.item.CustomItemService customItems;
    private ProgressListener progress;
    private final java.util.Set<String> debugModules = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<String, NexusLogger> moduleLoggers = new java.util.concurrent.ConcurrentHashMap<>();
    private BukkitTask updateTask;
    private dev.nexus.core.util.StaggeredTask<java.util.UUID> autosaveTask;
    private BukkitTask cleanupTask;
    private BukkitTask backupTask;
    private volatile String dateFormat = "yyyy-MM-dd";

    @Override
    public void onEnable() {
        logger = new NexusLogger(getLogger(), false);
        try {
            configs = new ConfigService();
            config = configs.load(this, "config.yml");
            logger.setDebug(config.getBoolean("debug", false));

            integrationsConfig = configs.load(this, "integrations.yml");
            integrations = new IntegrationService(getServer(), logger);
            versions = new VersionService(this, logger);
            sounds = new SoundService();
            messageService = new MessageService(configs, (player, text) -> integrations.applyPlaceholders(player, text),
                    (player, sound) -> sounds.play(player, sound));
            messages = messageService.load(this, "messages.yml");
            time = new TimeFormatter();
            cooldowns = new CooldownService();
            modules = new ModuleRegistry(logger);
            permissions = new PermissionService(integrations);
            economy = new EconomyService(logger);
            placeholders = new PlaceholderService(this, integrations, logger);
            teleports = new TeleportService(this, messages, sounds);
            chatInput = new ChatInputService(this, messages);
            commands = new CommandService(this, messages, permissions, logger);

            database = new DatabaseService(DatabaseSettings.from(config.getSection("database")), getDataFolder(), logger);
            backups = new dev.nexus.core.database.BackupService(database,
                    new java.io.File(getDataFolder(), "backups"), logger);
            backups.configure(config.getInt("backups.keep", 10), config.getBoolean("backups.before-migrations", true));
            database.attachBackups(backups);
            players = new PlayerDataService(this, database, integrations, logger);
            cooldowns.attachStore(database);
            audit = new AuditLog(database, logger);
            audit.setEventPlugin(this);
            once = new dev.nexus.core.once.OnceGuard(database);
            ledger = new dev.nexus.core.ledger.Ledgers(economy, once);
            journal = new dev.nexus.core.ledger.MoneyJournal(database, ledger, getLogger());
            placedBlocks = new PlacedBlockTracker(this);
            customItems = new dev.nexus.core.item.CustomItemService(getLogger());
            dev.nexus.core.item.ExternalItemProviders.all(integrations).forEach(customItems::register);
            progress = new ProgressListener(this, placedBlocks);
        } catch (Exception e) {
            if (e instanceof IllegalStateException && String.valueOf(e.getMessage()).startsWith("Could not connect")) {
                getLogger().severe("NexusCore failed to start: " + e.getMessage()); // a setup problem, not a bug: no stack trace
            } else {
                getLogger().log(Level.SEVERE, "NexusCore failed to start: " + e.getMessage(), e);
            }
            getLogger().severe("Disabling NexusCore. Nexus plugins that depend on it will not load.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        maps = new dev.nexus.core.integration.MapMarkerService(this, integrations);
        applySettings();
        versions.checkEnvironment();
        integrations.detect();
        economy.refresh(getServer());

        var pm = getServer().getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(players, this);
        pm.registerEvents(teleports, this);
        pm.registerEvents(chatInput, this);
        pm.registerEvents(commands, this);
        pm.registerEvents(cooldowns, this);
        pm.registerEvents(progress, this);
        coreCommand = CoreCommand.create(this);
        commands.register(coreCommand);

        registerCorePlaceholders();
        placeholders.hookPlaceholderApi();
        scheduleTasks();

        Nexus.set(this);
        getServer().getServicesManager().register(NexusAPI.class, this, this, ServicePriority.Normal);
        logger.info("NexusCore " + version() + " enabled (" + database.type() + " storage).");
    }

    @Override
    public void onDisable() {
        // let running money moves finish while the database is still open
        if (journal != null) {
            journal.shutdown();
        }
        Nexus.set(null);
        if (maps != null) {
            maps.shutdown();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (autosaveTask != null) {
            autosaveTask.cancel();
        }
        if (cleanupTask != null) {
            cleanupTask.cancel();
        }
        if (updateTask != null) {
            updateTask.cancel();
        }
        if (backupTask != null) {
            backupTask.cancel();
        }
        if (teleports != null) {
            teleports.cancelAll();
        }
        if (chatInput != null) {
            chatInput.cancelAll();
        }
        if (commands != null) {
            commands.unregisterAll(this);
        }
        if (placeholders != null) {
            placeholders.unhookPlaceholderApi();
        }
        if (players != null) {
            players.saveAllBlocking();
        }
        if (database != null) {
            database.close();
        }
    }

    /** Re-reads config.yml and messages.yml and applies them; then reloads registered modules. */
    public java.util.List<String> reloadEverything() {
        dev.nexus.core.message.TextFormatter.clearCache();
        configs.reloadAll(this);
        messages.reload();
        logger.setDebug(config.getBoolean("debug", false));
        applySettings();
        integrations.detect();
        economy.refresh(getServer());
        placeholders.hookPlaceholderApi();
        scheduleTasks();
        java.util.List<String> failed = new java.util.ArrayList<>(modules.reloadAll());
        java.util.List<String> coreBroken = configs.errors(this);
        if (!coreBroken.isEmpty()) {
            failed.add(getName() + " " + String.join(", ", coreBroken));
        }
        for (dev.nexus.core.api.NexusModule module : modules.all()) {
            java.util.List<String> broken = configs.errors(module.plugin());
            if (!broken.isEmpty() && !failed.contains(module.name())) {
                failed.add(module.name() + " " + String.join(", ", broken));
            }
        }
        getServer().getPluginManager().callEvent(new NexusReloadEvent());
        return failed;
    }

    private void applySettings() {
        integrations.configure(integrationsConfig.getSection("integrations"));
        // Older configs switched integrations off in config.yml; keep honouring that.
        ConfigurationSection integ = config.getSection("integrations");
        if (integ != null) {
            for (String key : integ.getKeys(false)) {
                if (integ.isBoolean(key) && !integ.getBoolean(key)) {
                    for (IntegrationService.Known known : IntegrationService.KNOWN) {
                        if (known.name().equalsIgnoreCase(key) || known.pluginNames().stream().anyMatch(n -> n.equalsIgnoreCase(key))) {
                            integrations.setAllowed(known.name(), false);
                        }
                    }
                }
            }
        }
        versions.configure(config.getSection("versions"));
        if (maps != null) {
            maps.configure(config.getInt("maps.refresh-seconds", 30));
        }
        messageService.language().configure(config.getString("language", "en"), config.getBoolean("per-player-language", false));
        audit.setLogToConsole(config.getBoolean("admin-log.console", true));
        placedBlocks.configure(config.getBoolean("progress.track-placed-blocks", true),
                config.getInt("progress.max-tracked-per-chunk", 4096));
        java.util.Set<ProgressType> types = java.util.EnumSet.allOf(ProgressType.class);
        for (String off : config.getStringList("progress.disabled-types")) {
            try {
                types.remove(ProgressType.valueOf(off.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                logger.warn("progress.disabled-types: unknown type '" + off + "'");
            }
        }
        progress.setEnabledTypes(types);
        commands.configureConflicts(config.getBoolean("command-conflicts.take-over", true),
                config.getStringList("command-conflicts.leave-to-others"));
        economy.configure(config.getString("economy.format", "#,##0.00"),
                config.getString("economy.currency-symbol", "$"),
                config.getBoolean("economy.use-provider-format", true));

        Map<String, String> overrides = new HashMap<>();
        ConfigurationSection po = config.getSection("permission-overrides");
        if (po != null) {
            for (String key : po.getKeys(false)) {
                overrides.put(key, po.getString(key));
            }
        }
        permissions.setOverrides(overrides);

        teleports.configure(new TeleportRequest(
                        Math.max(0, config.getInt("teleport.default-delay-seconds", 3)),
                        config.getBoolean("teleport.cancel-on-move", true),
                        config.getBoolean("teleport.cancel-on-damage", true),
                        config.getBoolean("teleport.check-safe-destination", true),
                        config.getString("teleport.bypass-delay-permission", "nexus.teleport.bypass-delay"),
                        "generic"),
                "teleport-countdown", "teleport-success", "teleport-cancelled");

        sounds.load(config.getSection("sounds"));
        chatInput.configure(config.getStringList("chat-input.cancel-words"), config.getInt("chat-input.timeout-seconds", 30));
        time.setLabels(
                messages.file().getString("time.weeks", "w"),
                messages.file().getString("time.days", "d"),
                messages.file().getString("time.hours", "h"),
                messages.file().getString("time.minutes", "m"),
                messages.file().getString("time.seconds", "s"),
                messages.file().getString("time.now", "now"));
        time.setDateFormats(config.getString("formats.date", "yyyy-MM-dd"),
                config.getString("formats.date-time", "yyyy-MM-dd HH:mm"));
        String fmt = config.getString("formats.date", "yyyy-MM-dd");
        try {
            new SimpleDateFormat(fmt, Locale.ROOT);
            dateFormat = fmt;
        } catch (IllegalArgumentException e) {
            logger.warn("Invalid formats.date '" + fmt + "', using yyyy-MM-dd");
            dateFormat = "yyyy-MM-dd";
        }
    }

    private void scheduleTasks() {
        if (autosaveTask != null) {
            autosaveTask.cancel();
        }
        if (cleanupTask != null) {
            cleanupTask.cancel();
        }
        if (backupTask != null) {
            backupTask.cancel();
            backupTask = null;
        }
        long backupHours = config.getLong("backups.interval-hours", 0);
        if (backupHours > 0) {
            long ticks = backupHours * 72_000L;
            backupTask = getServer().getScheduler().runTaskTimer(this, () -> backups.backupAsync("scheduled")
                    .thenAccept(file -> logger.info("Scheduled backup written: " + file.getName())), ticks, ticks);
        }
        long autosaveTicks = Math.max(30, config.getLong("player-data.autosave-interval-seconds", 300)) * 20L;
        // Each online profile is saved once per interval, spread over the interval rather than all in one tick.
        autosaveTask = dev.nexus.core.util.StaggeredTask.start(this, autosaveTicks, 20L,
                20L + dev.nexus.core.util.StaggeredTask.offset("core", 20L * 30), () -> {
                    players.purgeStalePreloads();
                    return players.onlineIds();
                }, uuid -> players.saveAsync(uuid));
        cleanupTask = getServer().getScheduler().runTaskTimerAsynchronously(this, cooldowns::purgeExpired, 6000L, 6000L);
        if (updateTask != null) {
            updateTask.cancel();
            updateTask = null;
        }
        if (config.getBoolean("versions.update-check.enabled", false)) {
            String url = config.getString("versions.update-check.url", "");
            long hours = Math.max(1, config.getLong("versions.update-check.interval-hours", 12));
            updateTask = getServer().getScheduler().runTaskTimerAsynchronously(this,
                    () -> versions.checkForUpdate(url), 200L, hours * 72_000L);
        }
    }

    private void registerCorePlaceholders() {
        placeholders.register("core", (OfflinePlayer player, String params) -> {
            if (player == null) {
                return null;
            }
            Optional<NexusPlayer> profile = players.get(player.getUniqueId());
            return switch (params) {
                case "name" -> player.getName();
                case "playtime" -> profile.map(p -> String.valueOf(p.playtimeSeconds())).orElse("0");
                case "playtime_formatted" -> profile.map(p -> time.formatSeconds(p.playtimeSeconds())).orElse(time.formatSeconds(0));
                case "first_join" -> profile.map(p -> new SimpleDateFormat(dateFormat, Locale.ROOT).format(new Date(p.firstJoin()))).orElse("");
                case "bedrock" -> String.valueOf(profile.map(NexusPlayer::isBedrock).orElse(false));
                case "balance" -> String.valueOf(economy.getBalance(player));
                case "balance_formatted" -> economy.format(economy.getBalance(player));
                case "modules" -> String.valueOf(modules.all().size());
                default -> null;
            };
        });
    }

    // ---- integration refresh ----

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        economy.refresh(getServer());
    }

    @EventHandler
    public void onServiceUnregister(ServiceUnregisterEvent event) {
        economy.refresh(getServer());
    }

    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        if (event.getPlugin() == this) {
            return;
        }
        integrations.detect();
        economy.refresh(getServer());
        if (IntegrationService.PLACEHOLDER_API.equals(event.getPlugin().getName())) {
            placeholders.hookPlaceholderApi();
        }
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (event.getPlugin() == this) {
            return;
        }
        modules.unregister(event.getPlugin());
        economy.currencies().unregisterAll(event.getPlugin());
        configs.unload(event.getPlugin());
        messageService.unload(event.getPlugin());
        getServer().getScheduler().runTask(this, () -> {
            integrations.detect();
            economy.refresh(getServer());
        });
    }

    // ---- NexusAPI ----

    @Override
    public org.bukkit.plugin.Plugin plugin() {
        return this;
    }

    @Override
    public String version() {
        return getPluginMeta().getVersion();
    }

    @Override
    public ConfigService configs() {
        return configs;
    }

    public ConfigFile coreConfig() {
        return config;
    }

    /** The {@code /nexus} command; other Nexus plugins may add sub-commands to it. */
    @Override
    public NexusCommand coreCommand() {
        return coreCommand;
    }

    @Override
    public SoundService sounds() {
        return sounds;
    }

    @Override
    public CommandService commands() {
        return commands;
    }

    @Override
    public MessageService messages() {
        return messageService;
    }

    @Override
    public MessageBundle coreMessages() {
        return messages;
    }

    @Override
    public dev.nexus.core.database.BackupService backups() {
        return backups;
    }

    @Override
    public DatabaseService database() {
        return database;
    }

    @Override
    public PlayerDataService players() {
        return players;
    }

    @Override
    public PermissionService permissions() {
        return permissions;
    }

    @Override
    public EconomyService economy() {
        return economy;
    }

    @Override
    public PlaceholderService placeholders() {
        return placeholders;
    }

    @Override
    public dev.nexus.core.integration.MapMarkerService maps() {
        return maps;
    }

    @Override
    public IntegrationService integrations() {
        return integrations;
    }

    @Override
    public TeleportService teleports() {
        return teleports;
    }

    @Override
    public CooldownService cooldowns() {
        return cooldowns;
    }

    @Override
    public ChatInputService chatInput() {
        return chatInput;
    }

    @Override
    public TimeFormatter time() {
        return time;
    }

    @Override
    public ModuleRegistry modules() {
        return modules;
    }

    public NexusLogger nexusLogger() {
        return logger;
    }

    @Override
    public NexusLogger logger() {
        return logger;
    }

    @Override
    public NexusLogger logger(org.bukkit.plugin.Plugin plugin) {
        String id = plugin.getName().toLowerCase(Locale.ROOT);
        return moduleLoggers.computeIfAbsent(id,
                k -> new NexusLogger(plugin.getLogger(), () -> logger.isDebug() || debugModules.contains(k)));
    }

    /** Turns debug output on or off for one plugin (by plugin name, case-insensitive). */
    public void setModuleDebug(String pluginName, boolean on) {
        String id = pluginName.toLowerCase(Locale.ROOT);
        if (on) {
            debugModules.add(id);
        } else {
            debugModules.remove(id);
        }
    }

    public boolean isModuleDebug(String pluginName) {
        return debugModules.contains(pluginName.toLowerCase(Locale.ROOT));
    }

    @Override
    public VersionService versions() {
        return versions;
    }

    @Override
    public dev.nexus.core.region.RegionService regions() {
        return regions;
    }

    @Override
    public AuditLog audit() {
        return audit;
    }

    @Override
    public PlacedBlockTracker placedBlocks() {
        return placedBlocks;
    }

    @Override
    public dev.nexus.core.item.CustomItemService customItems() {
        return customItems;
    }

    @Override
    public dev.nexus.core.ledger.LedgerService ledger() {
        return ledger;
    }

    /** The registry that lets NexusEconomy plug in an atomic implementation. */
    public dev.nexus.core.ledger.Ledgers ledgers() {
        return ledger;
    }

    @Override
    public dev.nexus.core.ledger.MoneyJournal journal() {
        return journal;
    }

    @Override
    public dev.nexus.core.once.OnceGuard once() {
        return once;
    }

    @Override
    public dev.nexus.core.flag.FlagRegistry flags() {
        return flags;
    }

    @Override
    public dev.nexus.core.admin.AdminSectionRegistry adminSections() {
        return adminSections;
    }

    @Override
    public dev.nexus.core.capability.CapabilityService capabilities() {
        return capabilities;
    }

    @Override
    public java.util.List<String> reloadAll() {
        return reloadEverything();
    }
}
