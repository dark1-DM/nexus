package dev.nexus.core.command;

import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * One sub-command of a {@link NexusCommand}. Usage and description texts are read from the owning plugin's
 * messages at {@code commands.<command>.<sub>.usage} / {@code .description}, so they can be translated.
 */
public final class SubCommand {

    private final String name;
    private final List<String> aliases = new ArrayList<>();
    private String permission;
    private boolean playerOnly;
    private int minArgs;
    private boolean hidden;
    private Consumer<CommandContext> executor = ctx -> { };
    private BiFunction<CommandSender, String[], List<String>> completer;

    private SubCommand(String name) {
        this.name = name.toLowerCase(Locale.ROOT);
    }

    public static SubCommand of(String name) {
        return new SubCommand(name);
    }

    public SubCommand aliases(String... names) {
        for (String n : names) {
            aliases.add(n.toLowerCase(Locale.ROOT));
        }
        return this;
    }

    public SubCommand permission(String permission) {
        this.permission = permission;
        return this;
    }

    public SubCommand playerOnly() {
        this.playerOnly = true;
        return this;
    }

    /** Minimum number of arguments after the sub-command name; fewer shows the usage message. */
    public SubCommand minArgs(int count) {
        this.minArgs = count;
        return this;
    }

    /** Leaves the sub-command out of the help list and tab completion. */
    public SubCommand hidden() {
        this.hidden = true;
        return this;
    }

    public SubCommand executes(Consumer<CommandContext> executor) {
        this.executor = executor;
        return this;
    }

    /** Tab completion for the sub-command's arguments; {@code args} excludes the sub-command name. */
    public SubCommand completes(BiFunction<CommandSender, String[], List<String>> completer) {
        this.completer = completer;
        return this;
    }

    public String name() {
        return name;
    }

    public List<String> aliases() {
        return List.copyOf(aliases);
    }

    public boolean matches(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        return name.equals(lower) || aliases.contains(lower);
    }

    public String permission() {
        return permission;
    }

    public boolean isPlayerOnly() {
        return playerOnly;
    }

    public int minArgs() {
        return minArgs;
    }

    public boolean isHidden() {
        return hidden;
    }

    Consumer<CommandContext> executor() {
        return executor;
    }

    /** The completer set with {@link #completes}, or null when completion is inferred from the usage text. */
    BiFunction<CommandSender, String[], List<String>> completer() {
        return completer;
    }
}
