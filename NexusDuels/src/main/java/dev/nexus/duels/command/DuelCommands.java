package dev.nexus.duels.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.duels.Arena;
import dev.nexus.duels.DuelService;
import dev.nexus.duels.DuelStore;
import dev.nexus.duels.Match;
import dev.nexus.duels.NexusDuels;
import dev.nexus.duels.menu.DuelsMenu;
import dev.nexus.duels.menu.LadderMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/** /duel: challenge, accept, deny, spectate, leave, stats, top; staff: arena, reload. */
public final class DuelCommands {

    private DuelCommands() {
    }

    public static void registerAll(NexusDuels plugin) {
        MessageBundle msg = plugin.messages();
        DuelService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "duel", "duel", List.of("duels", "pvp1v1"), "nexusduels.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                openMenu(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.fallback(ctx -> {
            if (!ctx.isPlayer()) {
                ctx.reply("error.player-only");
                return;
            }
            challenge(plugin, ctx);
        }, (s, args) -> args.length == 1 ? plugin.getServer().getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList() : List.of());
        cmd.addSub(SubCommand.of("challenge").playerOnly().minArgs(1).executes(ctx -> challenge(plugin, ctx))
                .completes((s, args) -> args.length == 1 ? dev.nexus.core.command.PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("accept").playerOnly().executes(ctx -> plugin.accept(ctx.player())));
        cmd.addSub(SubCommand.of("deny").playerOnly().executes(ctx -> msg.send(ctx.player(), service.deny(ctx.player()) ? "challenge.denied" : "challenge.none")));
        cmd.addSub(SubCommand.of("spectate").playerOnly().permission("nexusduels.spectate").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                msg.send(ctx.player(), "error.offline");
                return;
            }
            DuelService.Result r = service.spectate(ctx.player(), target);
            msg.send(ctx.player(), r == DuelService.Result.OK ? "spectate.on" : r == DuelService.Result.BUSY_YOU ? "result.busy-you" : "spectate.none");
        }).completes((s, args) -> args.length == 1 ? service.running().stream().flatMap(m -> java.util.stream.Stream.of(m.firstName(), m.secondName())).toList() : List.of()));
        cmd.addSub(SubCommand.of("leave").playerOnly().executes(ctx -> msg.send(ctx.player(), service.stopWatching(ctx.player()) ? "spectate.off" : "spectate.not")));
        cmd.addSub(SubCommand.of("stats").playerOnly().executes(ctx -> {
            Player who = ctx.size() > 0 ? plugin.getServer().getPlayerExact(ctx.arg(0)) : ctx.player();
            if (who == null) {
                msg.send(ctx.player(), "error.offline");
                return;
            }
            service.store().ratingOf(who.getUniqueId(), service.settings().startRating()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    msg.send(ctx.player(), "stats.line", Placeholders.of("player", who.getName(), "rating", r.rating(), "wins", r.wins()).add("losses", r.losses()).add("streak", r.streak()))));
        }).completes((s, args) -> args.length == 1 ? dev.nexus.core.command.PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("top").playerOnly().executes(ctx -> service.store().top(100, service.settings().placementGames()).thenAccept(list ->
                plugin.getServer().getScheduler().runTask(plugin, () -> new LadderMenu(plugin, list, null).open(ctx.player())))));
        cmd.addSub(SubCommand.of("arenas").executes(ctx -> {
            if (service.arenas().isEmpty()) {
                msg.send(ctx.sender(), "arena.none");
            }
            for (Arena a : service.arenas()) {
                msg.send(ctx.sender(), "arena.line", Placeholders.of("id", a.id(), "name", a.name(), "state", !a.complete() ? "incomplete" : service.arenaBusy(a.id()) ? "busy" : "free"));
            }
        }));
        cmd.addSub(SubCommand.of("arena").permission("nexusduels.admin.arena").playerOnly().minArgs(2).executes(ctx -> arena(plugin, ctx))
                .completes((s, args) -> args.length == 1 ? List.of("create", "set", "delete") : args.length == 2 ? service.arenas().stream().map(Arena::id).toList()
                        : args.length == 3 ? List.of("first", "second", "spectate") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusduels.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void openMenu(NexusDuels plugin, Player p) {
        plugin.service().store().ratingOf(p.getUniqueId(), plugin.service().settings().startRating()).thenAccept(r ->
                plugin.getServer().getScheduler().runTask(plugin, () -> new DuelsMenu(plugin, r).open(p)));
    }

    private static void challenge(NexusDuels plugin, CommandContext ctx) {
        MessageBundle msg = plugin.messages();
        DuelService service = plugin.service();
        Player from = ctx.player();
        Player to = plugin.getServer().getPlayerExact(ctx.arg(0));
        if (to == null) {
            msg.send(from, "error.offline");
            return;
        }
        double wager = 0;
        int best = service.settings().defaultBestOf();
        if (ctx.size() > 1) {
            OptionalDouble w = ctx.doubleArg(1, 0, 1_000_000_000);
            if (w.isEmpty()) {
                msg.send(from, "error.number");
                return;
            }
            wager = w.getAsDouble();
            if (wager > 0 && !from.hasPermission("nexusduels.wager")) {
                msg.send(from, "result.no-wager-permission");
                return;
            }
        }
        if (ctx.size() > 2) {
            OptionalInt b = ctx.intArg(2, 1, 99);
            if (b.isEmpty()) {
                msg.send(from, "error.number");
                return;
            }
            best = b.getAsInt();
        }
        DuelService.Result r = service.challenge(from, to, wager, best);
        Placeholders ph = Placeholders.of("player", to.getName(), "wager", plugin.nexus().economy().format(wager)).add("best", best).add("min", plugin.nexus().economy().format(service.settings().minWagerCents() / 100.0))
                .add("max", plugin.nexus().economy().format(service.settings().maxWagerCents() / 100.0)).add("seconds", service.settings().requestSeconds());
        msg.send(from, "result." + name(r), ph);
        if (r == DuelService.Result.OK) {
            msg.send(to, wager > 0 ? "challenge.incoming-wager" : "challenge.incoming", ph.add("from", from.getName()));
        }
    }

    private static void arena(NexusDuels plugin, CommandContext ctx) {
        MessageBundle msg = plugin.messages();
        DuelService service = plugin.service();
        Player p = ctx.player();
        String action = ctx.arg(0).toLowerCase(Locale.ROOT);
        String id = ctx.arg(1).toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,32}")) {
            msg.send(p, "arena.bad-id");
            return;
        }
        var file = plugin.arenasFile();
        switch (action) {
            case "create" -> {
                if (file.getSection("arenas." + id) != null) {
                    msg.send(p, "arena.exists", Placeholders.of("id", id));
                    return;
                }
                file.set("arenas." + id + ".name", id);
                file.save();
                service.putArena(new Arena(id, id, null, null, null));
                msg.send(p, "arena.created", Placeholders.of("id", id));
            }
            case "set" -> {
                String where = ctx.size() > 2 ? ctx.arg(2).toLowerCase(Locale.ROOT) : "";
                if (file.getSection("arenas." + id) == null || !List.of("first", "second", "spectate").contains(where)) {
                    msg.send(p, "arena.usage-set");
                    return;
                }
                StoredLocation here = StoredLocation.of(p.getLocation());
                file.set("arenas." + id + "." + where, DuelService.format(here));
                file.save();
                plugin.reloadArenas();
                msg.send(p, "arena.set", Placeholders.of("id", id, "where", where));
            }
            case "delete" -> {
                if (!service.removeArena(id)) {
                    msg.send(p, service.arenaBusy(id) ? "arena.busy" : "arena.unknown");
                    return;
                }
                file.set("arenas." + id, null);
                file.save();
                msg.send(p, "arena.deleted", Placeholders.of("id", id));
            }
            default -> msg.send(p, "arena.usage-set");
        }
    }

    private static String name(DuelService.Result r) {
        return r.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static String resultName(DuelService.Result r) {
        return name(r);
    }
}
