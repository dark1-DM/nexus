package dev.nexus.trade.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeRepository;
import dev.nexus.trade.TradeResult;
import dev.nexus.trade.TradeService;
import dev.nexus.trade.menu.HistoryMenu;
import dev.nexus.trade.menu.TradeMenus;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Registers /trade. Name and aliases come from config.yml under {@code commands.trade}. */
public final class TradeCommands {

    private TradeCommands() {
    }

    public static void registerAll(NexusTrade plugin) {
        plugin.nexus().commands().register(trade(plugin));
    }

    private static void report(NexusTrade plugin, Player player, TradeResult result, String other) {
        if (!result.success()) {
            plugin.messages().send(player, result.messageKey(), Placeholders.of("player", other, "max", plugin.trade().settings().maxItems()));
            plugin.nexus().sounds().play(player, "error");
        }
    }


    static NexusCommand trade(NexusTrade plugin) {
        TradeService trade = plugin.trade();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "trade", "trade", List.of("ntrade", "tr"), "nexustrade.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                openStartOrSession(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly().executes(ctx -> openStartOrSession(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("request").aliases("ask", "send").playerOnly().minArgs(1).executes(ctx ->
                ctx.onlinePlayerArg(0).ifPresent(target -> report(plugin, ctx.player(), trade.request(ctx.player(), target), target.getName())))
                .completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("accept").aliases("yes").playerOnly().executes(ctx -> {
            UUID from = null;
            if (ctx.size() > 0) {
                Optional<Player> p = ctx.onlinePlayerArg(0);
                if (p.isEmpty()) {
                    return;
                }
                from = p.get().getUniqueId();
            }
            report(plugin, ctx.player(), trade.accept(ctx.player(), from), ctx.arg(0, ""));
        }).completes((sender, args) -> args.length == 1 && sender instanceof Player p
                ? trade.incomingFor(p.getUniqueId()).values().stream().map(TradeService.Request::fromName).toList() : List.of()));
        cmd.addSub(SubCommand.of("deny").aliases("decline", "no").playerOnly().executes(ctx -> {
            UUID from = null;
            if (ctx.size() > 0) {
                Optional<Player> p = ctx.onlinePlayerArg(0);
                if (p.isEmpty()) {
                    return;
                }
                from = p.get().getUniqueId();
            }
            report(plugin, ctx.player(), trade.deny(ctx.player(), from), ctx.arg(0, ""));
        }).completes((sender, args) -> args.length == 1 && sender instanceof Player p
                ? trade.incomingFor(p.getUniqueId()).values().stream().map(TradeService.Request::fromName).toList() : List.of()));
        cmd.addSub(SubCommand.of("cancel").aliases("stop").playerOnly().executes(ctx -> {
            if (trade.isTrading(ctx.player().getUniqueId())) {
                trade.cancel(ctx.player(), "trade.cancelled-by");
            } else {
                report(plugin, ctx.player(), trade.withdrawRequest(ctx.player()), "");
            }
        }));
        cmd.addSub(SubCommand.of("toggle").aliases("off", "on").playerOnly().executes(ctx -> {
            boolean disabled = !trade.requestsDisabled(ctx.player().getUniqueId());
            trade.setRequestsDisabled(ctx.player().getUniqueId(), disabled);
            msg.send(ctx.player(), disabled ? "trade.toggled-off" : "trade.toggled-on");
        }));
        cmd.addSub(SubCommand.of("requests").playerOnly().executes(ctx -> TradeMenus.openRequests(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("history").permission("nexustrade.use").executes(ctx -> {
            if (ctx.size() > 0 && !ctx.sender().hasPermission("nexustrade.admin.history")) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            if (ctx.size() > 0) {
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> showHistory(plugin, ctx.sender(), uuid, name));
            } else if (ctx.isPlayer()) {
                TradeMenus.openHistory(plugin, ctx.player());
            } else {
                msg.send(ctx.sender(), "error.player-only");
            }
        }).completes((sender, args) -> args.length == 1 && sender.hasPermission("nexustrade.admin.history") ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("forcecancel").permission("nexustrade.admin.cancel").minArgs(1).executes(ctx ->
                ctx.onlinePlayerArg(0).ifPresent(target -> {
                    TradeResult result = trade.cancel(target, "trade.cancelled-staff");
                    if (result.success()) {
                        plugin.nexus().audit().record(ctx.sender(), plugin, "trade.forcecancel", target.getName(), "");
                        msg.send(ctx.sender(), "trade.forcecancelled", Placeholders.of("player", target.getName()));
                    } else {
                        msg.send(ctx.sender(), result.messageKey());
                    }
                })).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexustrade.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        cmd.fallback(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                return;
            }
            ctx.onlinePlayerArg(0).ifPresent(target -> report(plugin, ctx.player(), trade.request(ctx.player(), target), target.getName()));
        }, (sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
        return cmd;
    }

    private static void openStartOrSession(NexusTrade plugin, Player player) {
        if (plugin.trade().isTrading(player.getUniqueId())) {
            TradeMenus.open(plugin, plugin.trade().sessionOf(player.getUniqueId()), player);
        } else {
            TradeMenus.openStart(plugin, player);
        }
    }

    private static void showHistory(NexusTrade plugin, org.bukkit.command.CommandSender viewer, UUID uuid, String name) {
        if (viewer instanceof Player p) {
            new HistoryMenu(plugin, uuid, name).open(p);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        plugin.trade().repository().history(uuid, 15).thenAccept(list -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(viewer, "info.history-header", Placeholders.of("player", name, "count", list.size()));
            for (TradeRepository.Entry e : list) {
                plugin.messages().send(viewer, "info.history-entry", Placeholders.create().add("id", e.id())
                        .add("date", fmt.format(new Date(e.at()))).add("a", e.aName()).add("b", e.bName())
                        .add("a-gave", e.aItems() + " + " + e.aMoney()).add("b-gave", e.bItems() + " + " + e.bMoney()));
            }
        }));
    }
}
