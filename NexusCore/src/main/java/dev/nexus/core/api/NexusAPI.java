package dev.nexus.core.api;

import dev.nexus.core.command.CommandService;
import dev.nexus.core.config.ConfigService;
import dev.nexus.core.util.SoundService;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.economy.EconomyService;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.util.NexusLogger;
import dev.nexus.core.input.ChatInputService;
import dev.nexus.core.integration.IntegrationService;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.MessageService;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.placeholder.PlaceholderService;
import dev.nexus.core.player.PlayerDataService;
import dev.nexus.core.teleport.TeleportService;
import dev.nexus.core.util.CooldownService;
import dev.nexus.core.util.TimeFormatter;
import org.bukkit.plugin.Plugin;

/**
 * Entry point for Nexus plugins. Obtain it with {@link Nexus#api()} after NexusCore has enabled
 * (declare {@code depend: [NexusCore]} in plugin.yml).
 */
@dev.nexus.core.api.ApiStatus.Stable
public interface NexusAPI {

    /** The NexusCore plugin instance. */
    Plugin plugin();

    String version();

    ConfigService configs();

    MessageService messages();

    /** NexusCore's own messages (shared texts such as no-permission and teleport messages). */
    MessageBundle coreMessages();

    DatabaseService database();

    /** Database backups (manual, scheduled and before migrations). @since 2.0 */
    @ApiStatus.Experimental
    dev.nexus.core.database.BackupService backups();

    PlayerDataService players();

    PermissionService permissions();

    EconomyService economy();

    PlaceholderService placeholders();

    IntegrationService integrations();

    /** Web map markers (BlueMap); see {@link dev.nexus.core.integration.MapMarkerService}. Since API 5. */
    dev.nexus.core.integration.MapMarkerService maps();

    TeleportService teleports();

    CooldownService cooldowns();

    ChatInputService chatInput();

    TimeFormatter time();

    ModuleRegistry modules();

    /** Named sounds (success, error, menu-open, purchase, ...) configured in NexusCore's config.yml. */
    SoundService sounds();

    /** Registers commands with configurable names/aliases, permission checks, help and tab completion. */
    CommandService commands();

    /** The {@code /nexus} command, so Nexus plugins can add their own sub-commands (remove them on disable). */
    NexusCommand coreCommand();

    /** NexusCore's logger (debug output is shown only while debug mode is on). */
    NexusLogger logger();

    /**
     * A logger for a Nexus plugin: secrets are masked and debug lines show while global debug is on or while
     * {@code /nexus debug <plugin>} is on for that plugin.
     */
    NexusLogger logger(Plugin plugin);

    /** Server/Java checks, API compatibility ({@code versions().require(this, 2)}) and the optional update check. */
    dev.nexus.core.version.VersionService versions();

    /** Log of sensitive admin actions (table admin_log). */
    dev.nexus.core.audit.AuditLog audit();

    /** Which blocks players placed; the same data NexusProgressEvent#playerPlaced uses. */
    dev.nexus.core.progress.PlacedBlockTracker placedBlocks();

    /** Custom items by {@code namespace:id} (NexusItems, ItemsAdder, MMOItems, MythicMobs). API 3. */
    dev.nexus.core.item.CustomItemService customItems();

    /** Admin regions (NexusWorld) when installed; safe to call without it. API 8. */
    dev.nexus.core.region.RegionService regions();

    /** All-or-nothing money movement between several accounts. API 10. */
    dev.nexus.core.ledger.LedgerService ledger();

    /** Crash-safe pairing of a ledger move with plugin rows (bank, shops, contracts). Additive in API 10. */
    dev.nexus.core.ledger.MoneyJournal journal();

    /** Exactly-once claims shared through the database. API 10. */
    dev.nexus.core.once.OnceGuard once();

    /** Region/area flags plugins define. API 10. */
    dev.nexus.core.flag.FlagRegistry flags();

    /** Tiles plugins add to the NexusAdmin hub. API 10. */
    dev.nexus.core.admin.AdminSectionRegistry adminSections();

    /** What each plugin can do, queried instead of checking plugin names. API 10. */
    dev.nexus.core.capability.CapabilityService capabilities();

    /** Reloads NexusCore and every registered module; returns the names of modules that failed. */
    java.util.List<String> reloadAll();
}
