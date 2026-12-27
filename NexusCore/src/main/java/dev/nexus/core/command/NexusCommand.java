package dev.nexus.core.command;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.permission.PermissionService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * A Nexus command with sub-commands, permission checks, player/console handling, usage messages, help and tab
 * completion. Register it with {@link CommandService#register}; the command name, aliases and whether it is
 * enabled come from the plugin's config so server owners can change them.
 * <p>
 * Messages read from the owning plugin's bundle:
 * {@code commands.<id>.<sub>.usage}, {@code commands.<id>.<sub>.description}, {@code commands.<id>.help-header}.
 * Shared errors (no permission, player only, unknown sub-command, usage) come from NexusCore's messages.
 */
@dev.nexus.core.api.ApiStatus.Stable
public class NexusCommand extends Command {

    private final Plugin plugin;
    private final String id;
    private final MessageBundle messages;
    private final MessageBundle coreMessages;
    private final PermissionService permissions;
    private final Map<String, SubCommand> subs = new LinkedHashMap<>();
    private Consumer<CommandContext> defaultAction;
    private Consumer<CommandContext> fallback;
    private java.util.function.BiFunction<CommandSender, String[], List<String>> fallbackCompleter;

    /**
     * @param id           stable command id used for message keys and config ({@code commands.<id>})
     * @param name         the label actually registered (configurable)
     * @param messages     the owning plugin's messages
     */
    public NexusCommand(Plugin plugin, String id, String name, List<String> aliases, String basePermission,
                        MessageBundle messages, MessageBundle coreMessages, PermissionService permissions) {
        super(name.toLowerCase(Locale.ROOT));
        this.plugin = plugin;
        this.id = id.toLowerCase(Locale.ROOT);
        this.messages = messages;
        this.coreMessages = coreMessages;
        this.permissions = permissions;
        setAliases(new ArrayList<>(aliases));
        if (basePermission != null && !basePermission.isBlank()) {
            setPermission(permissions.resolve(basePermission));
        }
        setDescription(plugin.getName() + " command");
        setUsage("/" + getName() + " help");
        addSub(SubCommand.of("help").aliases("?").executes(this::sendHelp));
    }

    public String id() {
        return id;
    }

    public Plugin plugin() {
        return plugin;
    }

    /** Adds (or replaces) a sub-command. */
    public NexusCommand addSub(SubCommand sub) {
        subs.put(sub.name(), sub);
        return this;
    }

    /** Removes a sub-command, e.g. one another plugin added and is now disabling. */
    public NexusCommand removeSub(String name) {
        subs.remove(name);
        return this;
    }

    /** The sub-command registered under {@code name} (not aliases), if any. */
    public java.util.Optional<SubCommand> sub(String name) {
        return java.util.Optional.ofNullable(subs.get(name));
    }

    /** What happens when the command is run without arguments (default: help). E.g. open the plugin's main menu. */
    public NexusCommand defaultAction(Consumer<CommandContext> action) {
        this.defaultAction = action;
        return this;
    }

    /**
     * Runs when the first argument is not a sub-command, with all arguments (e.g. {@code /home base}).
     * Without a fallback the player gets the "unknown sub-command" message.
     */
    public NexusCommand fallback(Consumer<CommandContext> action,
                                 java.util.function.BiFunction<CommandSender, String[], List<String>> completer) {
        this.fallback = action;
        this.fallbackCompleter = completer;
        return this;
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String[] args) {
        if (getPermission() != null && !sender.hasPermission(getPermission())) {
            coreMessages.send(sender, "general.no-permission");
            return true;
        }
        try {
            if (args.length == 0) {
                CommandContext ctx = new CommandContext(sender, label, args, messages, coreMessages);
                if (defaultAction != null) {
                    defaultAction.accept(ctx);
                } else {
                    sendHelp(ctx);
                }
                return true;
            }
            SubCommand sub = find(args[0]);
            if (sub == null) {
                if (fallback != null) {
                    fallback.accept(new CommandContext(sender, label, args, messages, coreMessages));
                } else {
                    sendUnknown(sender, label, args[0]);
                }
                return true;
            }
            String[] rest = java.util.Arrays.copyOfRange(args, 1, args.length);
            CommandContext ctx = new CommandContext(sender, label, rest, messages, coreMessages);
            if (sub.permission() != null && !permissions.has(sender, sub.permission())) {
                coreMessages.send(sender, "general.no-permission");
                return true;
            }
            if (sub.isPlayerOnly() && !(sender instanceof Player)) {
                coreMessages.send(sender, "general.player-only");
                return true;
            }
            if (rest.length < sub.minArgs()) {
                sendUsage(sender, label, sub);
                return true;
            }
            sub.executor().accept(ctx);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Error running /" + label + " " + String.join(" ", args), e);
            coreMessages.send(sender, "general.command-error");
        }
        return true;
    }

    /** Sends the usage line of a sub-command. */
    public void sendUsage(CommandSender sender, String label, SubCommand sub) {
        sendClickable(sender, "command.usage", Placeholders.create().add("usage", usageText(label, sub)),
                "/" + label + " " + sub.name() + " ", null);
    }

    private String usageText(String label, SubCommand sub) {
        String key = "commands." + id + "." + sub.name() + ".usage";
        String raw = messages.exists(key) ? messages.file().getString(key, "") : "/<label> " + sub.name();
        return raw.replace("<label>", label).replace("{label}", label);
    }

    private void sendHelp(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String headerKey = "commands." + id + ".help-header";
        if (messages.exists(headerKey)) {
            messages.send(sender, headerKey, Placeholders.of("label", ctx.label()));
        } else {
            coreMessages.send(sender, "command.help-header", Placeholders.of("plugin", plugin.getName()));
        }
        for (SubCommand sub : subs.values()) {
            if (sub.isHidden() || sub.name().equals("help") || !canUse(sender, sub)) {
                continue;
            }
            String descKey = "commands." + id + "." + sub.name() + ".description";
            String desc = messages.exists(descKey) ? messages.file().getString(descKey, "") : "";
            sendClickable(sender, "command.help-entry", Placeholders.create()
                    .add("usage", usageText(ctx.label(), sub))
                    .parsed("description", desc), "/" + ctx.label() + " " + sub.name() + " ", desc);
        }
    }

    /** Says the sub-command is unknown, offering the closest one the sender may use when the input looks like a typo. */
    private void sendUnknown(CommandSender sender, String label, String input) {
        String typed = input.toLowerCase(Locale.ROOT);
        String best = null;
        int bestDistance = 3;
        for (SubCommand sub : subs.values()) {
            if (sub.isHidden() || !canUse(sender, sub)) {
                continue;
            }
            int distance = distance(typed, sub.name());
            if (distance < bestDistance && distance < typed.length()) {
                best = sub.name();
                bestDistance = distance;
            }
        }
        if (best == null) {
            coreMessages.send(sender, "command.unknown-subcommand", Placeholders.of("label", label));
            return;
        }
        String command = "/" + label + " " + best;
        sendClickable(sender, "command.did-you-mean", Placeholders.of("command", command), command, null);
    }

    /** Sends a core message that puts {@code command} in the player's chat box when clicked. */
    private void sendClickable(CommandSender sender, String key, Placeholders placeholders, String command, String hover) {
        Player viewer = sender instanceof Player p ? p : null;
        for (Component line : coreMessages.lines(key, placeholders, viewer)) {
            Component tip = hover == null || hover.isEmpty() ? coreMessages.get("command.click-hint", null, viewer)
                    : dev.nexus.core.message.TextFormatter.parse(hover);
            sender.sendMessage(line.clickEvent(ClickEvent.suggestCommand(command)).hoverEvent(HoverEvent.showText(tip)));
        }
    }

    /** Edit distance between two short words; swapping two neighbouring letters counts as one mistake. */
    static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }

    private boolean canUse(CommandSender sender, SubCommand sub) {
        return (sub.permission() == null || permissions.has(sender, sub.permission()))
                && (!sub.isPlayerOnly() || sender instanceof Player);
    }

    private SubCommand find(String input) {
        for (SubCommand sub : subs.values()) {
            if (sub.matches(input)) {
                return sub;
            }
        }
        return null;
    }

    public List<SubCommand> subCommands() {
        return List.copyOf(subs.values());
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String[] args) {
        if (getPermission() != null && !sender.hasPermission(getPermission())) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            for (SubCommand sub : subs.values()) {
                if (!sub.isHidden() && canUse(sender, sub) && sub.name().startsWith(prefix)) {
                    out.add(sub.name());
                }
            }
            if (fallbackCompleter != null) {
                for (String s : fallbackCompleter.apply(sender, args.length == 0 ? new String[]{""} : args)) {
                    if (s.toLowerCase(Locale.ROOT).startsWith(prefix) && !out.contains(s)) {
                        out.add(s);
                    }
                }
            }
            return out;
        }
        SubCommand sub = find(args[0]);
        if (sub == null) {
            if (fallbackCompleter != null) {
                String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
                for (String s : fallbackCompleter.apply(sender, args)) {
                    if (s.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        out.add(s);
                    }
                }
            }
            return out;
        }
        if (!canUse(sender, sub)) {
            return out;
        }
        String[] rest = java.util.Arrays.copyOfRange(args, 1, args.length);
        String prefix = rest[rest.length - 1].toLowerCase(Locale.ROOT);
        try {
            for (String s : sub.completer().apply(sender, rest)) {
                if (s.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(s);
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Tab completion failed for /" + alias, e);
        }
        return out;
    }
}
