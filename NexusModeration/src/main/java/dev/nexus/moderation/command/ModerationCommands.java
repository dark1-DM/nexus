package dev.nexus.moderation.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.moderation.Durations;
import dev.nexus.moderation.ModerationService;
import dev.nexus.moderation.NexusModeration;
import dev.nexus.moderation.PunishmentType;
import dev.nexus.moderation.menu.HistoryMenu;
import dev.nexus.moderation.menu.ReportsMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Registers /mod (with every action as a sub-command) and a short command for each action: /ban, /tempban, /unban, /mute,
 * /tempmute, /unmute, /warn, /kick, /history, /report, /reports. Names and aliases come from config.yml under {@code commands}.
 */
public final class ModerationCommands {

    private ModerationCommands() {
    }

    public static void registerAll(NexusModeration plugin) {
        MessageBundle msg = plugin.messages();
        var service = plugin.service();

        NexusCommand mod = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "mod", "mod", List.of("moderation"), "nexusmoderation.use", msg);
        if (mod != null) {
            mod.defaultAction(ctx -> {
                if (ctx.isPlayer() && ctx.sender().hasPermission("nexusmoderation.reports")) {
                    new ReportsMenu(plugin).open(ctx.player());
                } else {
                    mod.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                }
            });
            for (Action a : actions(plugin)) {
                mod.addSub(SubCommand.of(a.id).permission(a.permission).minArgs(a.minArgs).executes(a.run)
                        .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
            }
            mod.addSub(SubCommand.of("reload").permission("nexusmoderation.admin.reload").executes(ctx -> {
                plugin.reload();
                msg.send(ctx.sender(), "info.reloaded");
            }));
            plugin.nexus().commands().register(mod);
        }
        for (Action a : actions(plugin)) {
            NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), a.id, a.id, List.of(), a.permission, msg);
            if (cmd == null) {
                continue;
            }
            cmd.defaultAction(ctx -> {
                if (a.minArgs == 0) {
                    a.run.accept(ctx);
                } else {
                    msg.send(ctx.sender(), "usage." + a.id, Placeholders.of("label", ctx.label()));
                }
            });
            cmd.fallback(ctx -> {
                if (ctx.size() < a.minArgs) {
                    msg.send(ctx.sender(), "usage." + a.id, Placeholders.of("label", ctx.label()));
                    return;
                }
                a.run.accept(ctx);
            }, (s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
            plugin.nexus().commands().register(cmd);
        }
    }

    private record Action(String id, String permission, int minArgs, java.util.function.Consumer<CommandContext> run) {
    }

    private static List<Action> actions(NexusModeration plugin) {
        return List.of(
                new Action("ban", "nexusmoderation.ban", 1, ctx -> punish(plugin, ctx, PunishmentType.BAN, 0, 1)),
                new Action("tempban", "nexusmoderation.ban", 2, ctx -> timed(plugin, ctx, PunishmentType.BAN)),
                new Action("unban", "nexusmoderation.ban", 1, ctx -> lift(plugin, ctx, PunishmentType.BAN)),
                new Action("mute", "nexusmoderation.mute", 1, ctx -> punish(plugin, ctx, PunishmentType.MUTE, 0, 1)),
                new Action("tempmute", "nexusmoderation.mute", 2, ctx -> timed(plugin, ctx, PunishmentType.MUTE)),
                new Action("unmute", "nexusmoderation.mute", 1, ctx -> lift(plugin, ctx, PunishmentType.MUTE)),
                new Action("warn", "nexusmoderation.warn", 1, ctx -> punish(plugin, ctx, PunishmentType.WARN, 0, 1)),
                new Action("kick", "nexusmoderation.kick", 1, ctx -> punish(plugin, ctx, PunishmentType.KICK, 0, 1)),
                new Action("clearwarns", "nexusmoderation.warn", 1, ctx -> clearWarns(plugin, ctx)),
                new Action("history", "nexusmoderation.history", 1, ctx -> history(plugin, ctx)),
                new Action("reports", "nexusmoderation.reports", 0, ctx -> {
                    if (ctx.isPlayer()) {
                        new ReportsMenu(plugin).open(ctx.player());
                    } else {
                        ctx.reply("error.players-only");
                    }
                }),
                new Action("report", "nexusmoderation.report", 2, ctx -> report(plugin, ctx)));
    }

    private static void withTarget(NexusModeration plugin, CommandContext ctx, boolean checkExempt, BiConsumer<UUID, String> then) {
        PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> {
            if (checkExempt) {
                Player online = plugin.getServer().getPlayer(uuid);
                if (online != null && (online.hasPermission("nexusmoderation.exempt") || ctx.isPlayer() && online.equals(ctx.player()))) {
                    plugin.messages().send(ctx.sender(), "error.exempt", Placeholders.of("player", name));
                    return;
                }
            }
            then.accept(uuid, name);
        });
    }

    private static void punish(NexusModeration plugin, CommandContext ctx, PunishmentType type, long duration, int reasonFrom) {
        String reason = ctx.size() > reasonFrom ? ctx.joined(reasonFrom) : "";
        withTarget(plugin, ctx, true, (uuid, name) -> plugin.service().issue(type, uuid, name, ctx.sender(), reason, duration).whenComplete((p, error) -> {
            if (error != null) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not store a punishment", error);
                plugin.messages().send(ctx.sender(), "error.failed");
            } else {
                plugin.messages().send(ctx.sender(), "info.done", plugin.service().describe(p));
            }
        }));
    }

    private static void timed(NexusModeration plugin, CommandContext ctx, PunishmentType type) {
        OptionalLong ms = Durations.parse(ctx.arg(1));
        if (ms.isEmpty() || ms.getAsLong() == 0) {
            plugin.messages().send(ctx.sender(), "error.bad-duration", Placeholders.of("text", ctx.arg(1)));
            return;
        }
        punish(plugin, ctx, type, ms.getAsLong(), 2);
    }

    private static void lift(NexusModeration plugin, CommandContext ctx, PunishmentType type) {
        withTarget(plugin, ctx, false, (uuid, name) -> plugin.service().lift(type, uuid, name, ctx.sender()).thenAccept(n ->
                plugin.messages().send(ctx.sender(), n > 0 ? "info.lifted" : "error.nothing-to-lift",
                        Placeholders.of("player", name, "type", type.name().toLowerCase(java.util.Locale.ROOT)))));
    }

    private static void clearWarns(NexusModeration plugin, CommandContext ctx) {
        withTarget(plugin, ctx, false, (uuid, name) -> plugin.service().clearWarns(uuid, ctx.sender()).thenAccept(n ->
                plugin.messages().send(ctx.sender(), "info.warns-cleared", Placeholders.of("player", name, "count", n))));
    }

    private static void history(NexusModeration plugin, CommandContext ctx) {
        if (!ctx.isPlayer()) {
            ctx.reply("error.players-only");
            return;
        }
        withTarget(plugin, ctx, false, (uuid, name) -> new HistoryMenu(plugin, uuid, name).open(ctx.player()));
    }

    private static void report(NexusModeration plugin, CommandContext ctx) {
        if (!ctx.isPlayer()) {
            ctx.reply("error.players-only");
            return;
        }
        withTarget(plugin, ctx, false, (uuid, name) -> plugin.service().report(ctx.player(), uuid, name, ctx.joined(1)).thenAccept(out ->
                plugin.getServer().getScheduler().runTask(plugin, () -> plugin.messages().send(ctx.player(), switch (out) {
                    case FILED -> "info.reported";
                    case COOLDOWN -> "error.report-cooldown";
                    case TOO_MANY -> "error.report-limit";
                    case SELF -> "error.report-self";
                }, Placeholders.of("player", name)))));
    }
}
