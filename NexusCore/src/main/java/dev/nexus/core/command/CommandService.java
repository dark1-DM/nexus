package dev.nexus.core.command;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.util.NexusLogger;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registers {@link NexusCommand}s with configurable names and aliases, and removes them when their plugin disables.
 * <p>
 * Each plugin's config.yml can hold:
 * <pre>
 * commands:
 *   homes:                 # the command id
 *     enabled: true
 *     name: homes
 *     aliases: [h]
 * </pre>
 * Changing names or aliases takes effect after a server restart.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class CommandService implements Listener {

    private final Plugin owner;
    private final Server server;
    private final MessageBundle coreMessages;
    private final PermissionService permissions;
    private final NexusLogger logger;
    private final List<NexusCommand> registered = new CopyOnWriteArrayList<>();
    private volatile boolean takeOver = true;
    private volatile Set<String> leaveToOthers = Set.of();
    private boolean syncPending;

    public CommandService(Plugin owner, MessageBundle coreMessages, PermissionService permissions, NexusLogger logger) {
        this.owner = owner;
        this.server = owner.getServer();
        this.coreMessages = coreMessages;
        this.permissions = permissions;
        this.logger = logger;
    }

    /**
     * Creates a command whose name and aliases come from {@code config} at {@code commands.<id>}, falling back to
     * the given defaults. Returns null when the command is disabled in config.
     */
    public NexusCommand create(Plugin plugin, ConfigFile config, String id, String defaultName, List<String> defaultAliases,
                               String basePermission, MessageBundle messages) {
        ConfigurationSection section = config == null ? null : config.getSection("commands." + id);
        if (section != null && !section.getBoolean("enabled", true)) {
            logger.info("Command /" + defaultName + " of " + plugin.getName() + " is disabled in config.");
            return null;
        }
        String name = section != null ? section.getString("name", defaultName) : defaultName;
        List<String> aliases = section != null && section.isList("aliases") ? section.getStringList("aliases") : defaultAliases;
        return new NexusCommand(plugin, id, name, aliases, basePermission, messages, coreMessages, permissions);
    }

    /**
     * What to do when another plugin (for example EssentialsX) already owns a Nexus command name or alias such as
     * /kit or /sell. With {@code takeOver} the Nexus command wins and the other plugin keeps its
     * /plugin:command form; names in {@code leaveToOthers} are left alone. Vanilla commands are never replaced.
     */
    public void configureConflicts(boolean takeOver, List<String> leaveToOthers) {
        this.takeOver = takeOver;
        Set<String> leave = new HashSet<>();
        for (String name : leaveToOthers) {
            leave.add(name.toLowerCase(Locale.ROOT).replaceFirst("^/", ""));
        }
        this.leaveToOthers = Set.copyOf(leave);
    }

    /** Registers the command (no-op for null, so it can be chained with {@link #create}). */
    public void register(NexusCommand command) {
        if (command == null) {
            return;
        }
        String prefix = command.plugin().getName().toLowerCase(Locale.ROOT);
        server.getCommandMap().register(prefix, command);
        registered.add(command);
        claimLabels(command);
        scheduleCommandSync();
    }

    /**
     * Sends the updated command list to online players once, on the next tick. Paper builds each player's command
     * tree on another thread; doing that while a reload is still unregistering and registering commands throws
     * ConcurrentModificationException, so every change in one tick is batched into a single sync afterwards.
     */
    private void scheduleCommandSync() {
        if (syncPending || !owner.isEnabled() || server.getOnlinePlayers().isEmpty()) {
            return;
        }
        syncPending = true;
        server.getScheduler().runTask(owner, () -> {
            syncPending = false;
            server.getOnlinePlayers().forEach(Player::updateCommands);
        });
    }

    /** Points the command's plain name and aliases at it, taking them from other plugins when allowed. */
    private boolean claimLabels(NexusCommand command) {
        Map<String, Command> known = server.getCommandMap().getKnownCommands();
        String prefix = command.plugin().getName().toLowerCase(Locale.ROOT);
        List<String> labels = new ArrayList<>();
        labels.add(command.getName().toLowerCase(Locale.ROOT));
        command.getAliases().forEach(a -> labels.add(a.toLowerCase(Locale.ROOT)));
        boolean changed = false;
        for (String label : labels) {
            Command existing = known.get(label);
            if (existing == command) {
                continue;
            }
            if (existing == null) {
                known.put(label, command);
                changed = true;
                continue;
            }
            String owner = existing instanceof PluginIdentifiableCommand pic ? pic.getPlugin().getName() : null;
            if (!takeOver || leaveToOthers.contains(label) || owner == null || existing instanceof NexusCommand) {
                logger.warn("/" + label + " is already used by " + (owner == null ? "the server" : owner)
                        + "; " + command.plugin().getName() + "'s command is available as /" + prefix + ":"
                        + command.getName());
                continue;
            }
            known.put(label, command);
            changed = true;
            logger.info("/" + label + " now runs " + command.plugin().getName() + " instead of " + owner + " (theirs is still /"
                    + owner.toLowerCase(Locale.ROOT) + ":" + existing.getName() + "). Add it to command-conflicts.leave-to-others"
                    + " in NexusCore's config.yml to keep " + owner + "'s.");
        }
        return changed;
    }

    /** Plugins that enable after Nexus may have taken names in the meantime; claim them once everything is loaded. */
    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        boolean changed = false;
        for (NexusCommand command : registered) {
            changed |= claimLabels(command);
        }
        if (changed) {
            scheduleCommandSync();
        }
    }

    public List<NexusCommand> commands() {
        return List.copyOf(registered);
    }

    /** Unregisters every command owned by a plugin. */
    public void unregisterAll(Plugin plugin) {
        List<NexusCommand> remove = new ArrayList<>();
        for (NexusCommand command : registered) {
            if (command.plugin() == plugin) {
                remove.add(command);
            }
        }
        if (remove.isEmpty()) {
            return;
        }
        Map<String, Command> known = server.getCommandMap().getKnownCommands();
        for (NexusCommand command : remove) {
            command.unregister(server.getCommandMap());
            List<String> keys = new ArrayList<>();
            for (Map.Entry<String, Command> entry : known.entrySet()) {
                if (entry.getValue() == command) {
                    keys.add(entry.getKey());
                }
            }
            keys.forEach(known::remove);
            registered.remove(command);
        }
        scheduleCommandSync();
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        unregisterAll(event.getPlugin());
    }
}
