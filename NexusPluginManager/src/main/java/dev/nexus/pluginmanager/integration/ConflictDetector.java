package dev.nexus.pluginmanager.integration;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.pluginmanager.ServerSnapshot;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Finds overlaps between plugins using only the command map, the services manager and the plugin list.
 * It reports; it never changes anything.
 */
public final class ConflictDetector {

    private ConflictDetector() {
    }

    public static List<Finding> detect(Server server, ServerSnapshot snapshot) {
        List<Finding> out = new ArrayList<>(shadowedCommands(server));
        Set<String> seen = new java.util.HashSet<>();
        out.forEach(f -> seen.add(f.detail()));
        for (Finding declared : shadowedDeclaredLabels(server)) {
            if (seen.add(declared.detail())) {
                out.add(declared);
            }
        }
        out.sort(java.util.Comparator.comparing(Finding::detail));
        out.addAll(competingProviders(server, snapshot));
        return out;
    }

    /**
     * A command that lists a label (its name or an alias) which the server answers with a different command. This is
     * what happens when two plugins claim the same label: only one can win.
     */
    static List<Finding> shadowedCommands(Server server) {
        Map<String, Command> known = server.getCommandMap().getKnownCommands();
        Set<Command> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Finding> out = new ArrayList<>();
        for (Command command : List.copyOf(known.values())) {
            if (!seen.add(command)) {
                continue;
            }
            String loserPlugin = owner(command);
            if (loserPlugin == null) {
                continue;
            }
            List<String> labels = new ArrayList<>();
            labels.add(command.getName());
            labels.addAll(command.getAliases());
            for (String label : labels) {
                String key = label.toLowerCase(Locale.ROOT);
                Command winner = known.get(key);
                if (winner == null || winner == command) {
                    continue;
                }
                String winnerPlugin = owner(winner);
                String winnerName = winnerPlugin == null ? "the server" : winnerPlugin;
                if (winnerName.equalsIgnoreCase(loserPlugin)) {
                    continue;
                }
                out.add(new Finding(Finding.Type.COMMAND_SHADOWED, List.of(loserPlugin, winnerName),
                        "/" + key + " is listed by " + loserPlugin + " (as " + (key.equalsIgnoreCase(command.getName())
                                ? "its command" : "an alias of /" + command.getName()) + ") but answered by " + winnerName,
                        "Use /" + loserPlugin.toLowerCase(Locale.ROOT) + ":" + command.getName()
                                + " for the shadowed one, or change the alias in the plugin that should give way."));
            }
        }
        out.sort(java.util.Comparator.comparing(Finding::detail));
        return out;
    }

    /**
     * Labels that a plugin declares in its plugin.yml (command names and their aliases) but that the server answers
     * with another plugin's command. The server drops an alias that is already taken from the losing command's own
     * alias list, so the declaration in plugin.yml is the only place the loss can still be seen.
     */
    @SuppressWarnings("deprecation")
    static List<Finding> shadowedDeclaredLabels(Server server) {
        Map<String, Command> known = server.getCommandMap().getKnownCommands();
        List<Finding> out = new ArrayList<>();
        for (org.bukkit.plugin.Plugin plugin : server.getPluginManager().getPlugins()) {
            Map<String, Map<String, Object>> declared = plugin.getDescription().getCommands();
            if (declared == null) {
                continue;
            }
            for (Map.Entry<String, Map<String, Object>> entry : declared.entrySet()) {
                String command = entry.getKey();
                List<String> labels = new ArrayList<>();
                labels.add(command);
                Object aliases = entry.getValue() == null ? null : entry.getValue().get("aliases");
                if (aliases instanceof String single) {
                    labels.add(single);
                } else if (aliases instanceof List<?> list) {
                    list.forEach(a -> labels.add(String.valueOf(a)));
                }
                for (String label : labels) {
                    String key = label.toLowerCase(Locale.ROOT);
                    Command winner = known.get(key);
                    if (winner == null) {
                        continue;
                    }
                    String winnerPlugin = owner(winner);
                    String winnerName = winnerPlugin == null ? "the server" : winnerPlugin;
                    if (winnerName.equalsIgnoreCase(plugin.getName())) {
                        continue;
                    }
                    out.add(new Finding(Finding.Type.COMMAND_SHADOWED, List.of(plugin.getName(), winnerName),
                            "/" + key + " is listed by " + plugin.getName() + " (as " + (key.equalsIgnoreCase(command)
                                    ? "its command" : "an alias of /" + command) + ") but answered by " + winnerName,
                            "Use /" + plugin.getName().toLowerCase(Locale.ROOT) + ":" + command
                                    + " for the shadowed one, or change the alias in the plugin that should give way."));
                }
            }
        }
        return out;
    }

    private static String owner(Command command) {
        if (command instanceof NexusCommand nexus) {
            return nexus.plugin().getName();
        }
        if (command instanceof PluginIdentifiableCommand pic) {
            return pic.getPlugin().getName();
        }
        return null;
    }

    /** Several Vault permission or economy providers, or the Nexus system next to the one Nexus recommends. */
    static List<Finding> competingProviders(Server server, ServerSnapshot snapshot) {
        List<Finding> out = new ArrayList<>();
        boolean vault = snapshot.has("Vault");
        Set<String> permissionOwners = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> economyOwners = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (vault) {
            try {
                VaultProviders.read(server, permissionOwners, economyOwners);
            } catch (LinkageError e) {
                // Vault's classes are not usable here; the plugin-name check below still runs.
            }
        }
        if (snapshot.has("LuckPerms") && snapshot.exact("NexusPermissions").map(p -> p.enabled()).orElse(false)) {
            permissionOwners.add("LuckPerms");
            permissionOwners.add("NexusPermissions");
        }
        if (permissionOwners.size() > 1) {
            out.add(new Finding(Finding.Type.COMPETING_PERMISSIONS, List.copyOf(permissionOwners),
                    "More than one permission system is active: " + String.join(", ", permissionOwners),
                    "Keep one. LuckPerms is the permission authority for this server; NexusPermissions is not needed next to it."));
        }
        if (economyOwners.size() > 1) {
            out.add(new Finding(Finding.Type.COMPETING_ECONOMY, List.copyOf(economyOwners),
                    "More than one economy is registered or active: " + String.join(", ", economyOwners),
                    "Decide which one holds balances. Vault uses the provider with the highest priority; the others keep separate balances."));
        }
        return out;
    }
}
