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
        addSub(SubCommand.of("help").aliases("?").executes(this::sendHelp)
                .completes((sender, args) -> args.length <= 1 ? helpPages(sender) : List.of()));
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
                    String guess = closestSub(sender, args[0]);
                    if (guess != null) {
                        sendClickable(sender, "command.unknown-subcommand-suggest",
                                Placeholders.of("label", label, "suggestion", guess), "/" + label + " " + guess, null);
                    } else {
                        coreMessages.send(sender, "command.unknown-subcommand", Placeholders.of("label", label));
                    }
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

    /** Entries per page of {@code /<label> help}; keeps the list inside the chat window for large commands. */
    static final int HELP_PAGE_SIZE = 8;

    private List<SubCommand> helpEntries(CommandSender sender) {
        List<SubCommand> list = new ArrayList<>();
        for (SubCommand sub : subs.values()) {
            if (!sub.isHidden() && !sub.name().equals("help") && canUse(sender, sub)) {
                list.add(sub);
            }
        }
        return list;
    }

    private List<String> helpPages(CommandSender sender) {
        int pages = Math.max(1, (helpEntries(sender).size() + HELP_PAGE_SIZE - 1) / HELP_PAGE_SIZE);
        if (pages == 1) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= pages; i++) {
            out.add(Integer.toString(i));
        }
        return out;
    }

    private void sendHelp(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        List<SubCommand> entries = helpEntries(sender);
        int pages = Math.max(1, (entries.size() + HELP_PAGE_SIZE - 1) / HELP_PAGE_SIZE);
        int page = pageArg(ctx.arg(0), pages);
        String headerKey = "commands." + id + ".help-header";
        if (messages.exists(headerKey)) {
            messages.send(sender, headerKey, Placeholders.of("label", ctx.label()));
        } else {
            coreMessages.send(sender, "command.help-header", Placeholders.of("plugin", plugin.getName()));
        }
        int from = (page - 1) * HELP_PAGE_SIZE;
        for (SubCommand sub : entries.subList(from, Math.min(entries.size(), from + HELP_PAGE_SIZE))) {
            String descKey = "commands." + id + "." + sub.name() + ".description";
            String desc = messages.exists(descKey) ? messages.file().getString(descKey, "") : "";
            sendClickable(sender, desc.isBlank() ? "command.help-entry-bare" : "command.help-entry",
                    Placeholders.create().add("usage", usageText(ctx.label(), sub)).parsed("description", desc),
                    "/" + ctx.label() + " " + sub.name() + " ", desc);
        }
        if (pages > 1) {
            coreMessages.send(sender, "command.help-page", Placeholders.create()
                    .add("page", page).add("pages", pages).add("label", ctx.label())
                    .add("next", page % pages + 1));
        }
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

    private static int pageArg(String raw, int pages) {
        try {
            return Math.max(1, Math.min(pages, Integer.parseInt(raw)));
        } catch (NumberFormatException | NullPointerException e) {
            return 1;
        }
    }

    /** The sub-command the player most likely meant, or null when nothing is close. */
    private String closestSub(CommandSender sender, String input) {
        String wanted = input.toLowerCase(Locale.ROOT);
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (SubCommand sub : helpEntries(sender)) {
            List<String> names = new ArrayList<>(sub.aliases());
            names.add(sub.name());
            for (String name : names) {
                int d = name.startsWith(wanted) || (wanted.length() >= 3 && wanted.startsWith(name))
                        ? 0 : editDistance(wanted, name);
                if (d < bestDistance) {
                    bestDistance = d;
                    best = sub.name();
                }
            }
        }
        int allowed = wanted.length() <= 4 ? 1 : 2;
        return bestDistance <= allowed ? best : null;
    }

    private static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = cur;
            cur = swap;
        }
        return prev[b.length()];
    }

    /**
     * Completion for sub-commands without their own completer, read from the usage text:
     * {@code <player>} offers the online players and {@code <a|b|c>} or {@code [a|b|c]} offers the listed words.
     * Other placeholders (amounts, names, ids) offer nothing.
     */
    private List<String> inferFromUsage(SubCommand sub, String label, String[] typed) {
        String[] tokens = usageText(label, sub).trim().split("\\s+");
        int index = 2 + typed.length - 1;
        if (index >= tokens.length) {
            return List.of();
        }
        String inner = tokens[index].replaceAll("^[<\\[]+|[>\\]]+$", "");
        if (inner.contains("|")) {
            return List.of(inner.split("\\|"));
        }
        if (inner.equals("player")) {
            return PlayerArgs.online(plugin, typed[typed.length - 1]);
        }
        return List.of();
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
            List<String> candidates = sub.completer() != null
                    ? sub.completer().apply(sender, rest)
                    : inferFromUsage(sub, alias, rest);
            for (String s : candidates) {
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
