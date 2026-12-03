package dev.nexus.core.command;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * Arguments and helpers for one sub-command execution. Argument index 0 is the first argument after the
 * sub-command name. The {@code *Arg} helpers send NexusCore's standard error message and return empty on bad input.
 */
public final class CommandContext {

    private final CommandSender sender;
    private final String label;
    private final String[] args;
    private final MessageBundle messages;
    private final MessageBundle coreMessages;

    CommandContext(CommandSender sender, String label, String[] args, MessageBundle messages, MessageBundle coreMessages) {
        this.sender = sender;
        this.label = label;
        this.args = args;
        this.messages = messages;
        this.coreMessages = coreMessages;
    }

    public CommandSender sender() {
        return sender;
    }

    /** The player running the command; only call after checking {@link #isPlayer()} (or on player-only commands). */
    public Player player() {
        return (Player) sender;
    }

    public boolean isPlayer() {
        return sender instanceof Player;
    }

    public String label() {
        return label;
    }

    public int size() {
        return args.length;
    }

    public String[] args() {
        return args.clone();
    }

    public String arg(int index) {
        return index < args.length ? args[index] : null;
    }

    public String arg(int index, String def) {
        return index < args.length ? args[index] : def;
    }

    /** Joins all arguments from {@code index} with spaces (e.g. a description). */
    public String joined(int index) {
        return index >= args.length ? "" : String.join(" ", Arrays.copyOfRange(args, index, args.length));
    }

    public OptionalInt intArg(int index, int min, int max) {
        String raw = arg(index);
        try {
            int value = Integer.parseInt(raw);
            if (value < min || value > max) {
                coreMessages.send(sender, "general.number-out-of-range",
                        Placeholders.of("input", raw, "min", min, "max", max));
                return OptionalInt.empty();
            }
            return OptionalInt.of(value);
        } catch (NumberFormatException | NullPointerException e) {
            coreMessages.send(sender, "general.invalid-number", Placeholders.of("input", String.valueOf(raw)));
            return OptionalInt.empty();
        }
    }

    public OptionalDouble doubleArg(int index, double min, double max) {
        String raw = arg(index);
        try {
            double value = Double.parseDouble(raw);
            if (Double.isNaN(value) || Double.isInfinite(value) || value < min || value > max) {
                coreMessages.send(sender, "general.number-out-of-range",
                        Placeholders.of("input", raw, "min", min, "max", max));
                return OptionalDouble.empty();
            }
            return OptionalDouble.of(value);
        } catch (NumberFormatException | NullPointerException e) {
            coreMessages.send(sender, "general.invalid-number", Placeholders.of("input", String.valueOf(raw)));
            return OptionalDouble.empty();
        }
    }

    /** An online player by exact or partial name. */
    public Optional<Player> onlinePlayerArg(int index) {
        String raw = arg(index);
        Player player = raw == null ? null : Bukkit.getPlayer(raw);
        if (player == null) {
            coreMessages.send(sender, "general.player-not-online", Placeholders.of("player", String.valueOf(raw)));
        }
        return Optional.ofNullable(player);
    }

    /** Sends a message from the command's own plugin messages. */
    public void reply(String key) {
        messages.send(sender, key);
    }

    public void reply(String key, Placeholders placeholders) {
        messages.send(sender, key, placeholders);
    }

    public MessageBundle messages() {
        return messages;
    }

    public MessageBundle coreMessages() {
        return coreMessages;
    }
}
