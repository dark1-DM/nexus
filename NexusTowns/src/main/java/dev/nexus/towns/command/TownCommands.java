package dev.nexus.towns.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.towns.Amounts;
import dev.nexus.towns.NexusTowns;
import dev.nexus.towns.Result;
import dev.nexus.towns.Town;
import dev.nexus.towns.TownService;
import dev.nexus.towns.menu.TownMenu;
import dev.nexus.towns.menu.TownsMenu;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** /town: menu, create, invite, join, leave, kick, promote, demote, mayor, claim, unclaim, plot, deposit, withdraw, tax, open, close, rename, disband, info, list. */
public final class TownCommands {

    private TownCommands() {
    }

    /** Sends the message for a result (hops to the main thread when needed). */
    public static void report(NexusTowns plugin, Player p, Result r) {
        Runnable send = () -> plugin.messages().send(p, r.key());
        if (plugin.getServer().isPrimaryThread()) {
            send.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, send);
        }
    }

    public static void report(NexusTowns plugin, Player p, CompletableFuture<Result> f) {
        f.thenAccept(r -> report(plugin, p, r));
    }

    private static UUID resident(TownService svc, Player actor, String name) {
        Town t = svc.town(actor.getUniqueId());
        if (t == null) {
            return null;
        }
        for (Town.Resident r : t.residents().values()) {
            if (r.name().equalsIgnoreCase(name)) {
                return r.id();
            }
        }
        return null;
    }

    private static List<String> residentNames(TownService svc, org.bukkit.command.CommandSender s) {
        if (!(s instanceof Player p) || svc.town(p.getUniqueId()) == null) {
            return List.of();
        }
        return svc.town(p.getUniqueId()).residents().values().stream().map(Town.Resident::name).toList();
    }

    public static void registerAll(NexusTowns plugin) {
        MessageBundle msg = plugin.messages();
        TownService svc = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "town", "town", List.of("t", "towns"), "nexustowns.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            } else if (svc.town(ctx.player().getUniqueId()) == null) {
                new TownsMenu(plugin).open(ctx.player());
            } else {
                new TownMenu(plugin).open(ctx.player());
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            if (ctx.isPlayer()) {
                new TownsMenu(plugin).open(ctx.player());
                return;
            }
            for (Town t : svc.all()) {
                msg.send(ctx.sender(), "info.list-line", Placeholders.of("town", t.name(), "residents", String.valueOf(t.residents().size()), "mayor", t.residents().get(t.mayor()).name()));
            }
        }));
        cmd.addSub(SubCommand.of("info").executes(ctx -> {
            Town t = ctx.size() > 0 ? svc.byName(ctx.arg(0)) : ctx.isPlayer() ? svc.town(ctx.player().getUniqueId()) : null;
            if (t == null) {
                ctx.reply("error.not-in-town");
                return;
            }
            ctx.reply("info.town", Placeholders.create().add("town", t.name()).add("mayor", t.residents().get(t.mayor()).name())
                    .add("residents", String.valueOf(t.residents().size())).add("chunks", String.valueOf(svc.chunkCount(t)))
                    .add("limit", String.valueOf(svc.chunkLimit(t))).add("treasury", Amounts.format(t.treasuryCents())).add("tax", Amounts.format(t.taxCents())));
        }).completes((s, a) -> a.length == 1 ? svc.all().stream().map(Town::name).toList() : List.of()));
        cmd.addSub(SubCommand.of("create").playerOnly().minArgs(1).executes(ctx -> report(plugin, ctx.player(), svc.create(ctx.player(), ctx.arg(0)))));
        cmd.addSub(SubCommand.of("invite").playerOnly().minArgs(1).executes(ctx -> {
            var target = ctx.onlinePlayerArg(0);
            if (target.isEmpty()) {
                ctx.reply("error.no-player");
                return;
            }
            Result r = svc.invitePlayer(ctx.player(), target.get());
            report(plugin, ctx.player(), r);
            if (r == Result.OK) {
                msg.send(target.get(), "info.invited", Placeholders.of("town", svc.town(ctx.player().getUniqueId()).name()));
            }
        }));
        cmd.addSub(SubCommand.of("join").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.join(ctx.player(), ctx.size() > 0 ? ctx.arg(0) : null)))
                .completes((s, a) -> a.length == 1 ? svc.all().stream().map(Town::name).toList() : List.of()));
        cmd.addSub(SubCommand.of("leave").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.leave(ctx.player()))));
        cmd.addSub(SubCommand.of("kick").playerOnly().minArgs(1).executes(ctx -> {
            UUID id = resident(svc, ctx.player(), ctx.arg(0));
            report(plugin, ctx.player(), id == null ? Result.NOT_A_RESIDENT : svc.kick(ctx.player(), id));
        }).completes((s, a) -> a.length == 1 ? residentNames(svc, s) : List.of()));
        cmd.addSub(SubCommand.of("promote").playerOnly().minArgs(1).executes(ctx -> {
            UUID id = resident(svc, ctx.player(), ctx.arg(0));
            report(plugin, ctx.player(), id == null ? Result.NOT_A_RESIDENT : svc.setRole(ctx.player(), id, Town.Role.ASSISTANT));
        }).completes((s, a) -> a.length == 1 ? residentNames(svc, s) : List.of()));
        cmd.addSub(SubCommand.of("demote").playerOnly().minArgs(1).executes(ctx -> {
            UUID id = resident(svc, ctx.player(), ctx.arg(0));
            report(plugin, ctx.player(), id == null ? Result.NOT_A_RESIDENT : svc.setRole(ctx.player(), id, Town.Role.RESIDENT));
        }).completes((s, a) -> a.length == 1 ? residentNames(svc, s) : List.of()));
        cmd.addSub(SubCommand.of("mayor").playerOnly().minArgs(1).executes(ctx -> {
            UUID id = resident(svc, ctx.player(), ctx.arg(0));
            report(plugin, ctx.player(), id == null ? Result.NOT_A_RESIDENT : svc.transfer(ctx.player(), id));
        }).completes((s, a) -> a.length == 1 ? residentNames(svc, s) : List.of()));
        cmd.addSub(SubCommand.of("claim").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.claimChunk(ctx.player()))));
        cmd.addSub(SubCommand.of("unclaim").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.unclaimChunk(ctx.player()))));
        cmd.addSub(SubCommand.of("deposit").playerOnly().minArgs(1).executes(ctx -> {
            var cents = Amounts.parse(ctx.arg(0));
            if (cents.isEmpty()) {
                ctx.reply("error.bad-amount");
                return;
            }
            report(plugin, ctx.player(), svc.deposit(ctx.player(), cents.getAsLong()).thenApply(r -> r == Result.OK ? Result.OK : r));
        }));
        cmd.addSub(SubCommand.of("withdraw").playerOnly().minArgs(1).executes(ctx -> {
            var cents = Amounts.parse(ctx.arg(0));
            if (cents.isEmpty()) {
                ctx.reply("error.bad-amount");
                return;
            }
            report(plugin, ctx.player(), svc.withdraw(ctx.player(), cents.getAsLong()));
        }));
        cmd.addSub(SubCommand.of("tax").playerOnly().minArgs(1).executes(ctx -> {
            var cents = ctx.arg(0).equals("0") ? java.util.OptionalLong.of(0) : Amounts.parse(ctx.arg(0));
            if (cents.isEmpty()) {
                ctx.reply("error.bad-amount");
                return;
            }
            report(plugin, ctx.player(), svc.setTax(ctx.player(), cents.getAsLong()));
        }));
        cmd.addSub(SubCommand.of("open").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.setOpen(ctx.player(), true))));
        cmd.addSub(SubCommand.of("close").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.setOpen(ctx.player(), false))));
        cmd.addSub(SubCommand.of("rename").playerOnly().minArgs(1).executes(ctx -> report(plugin, ctx.player(), svc.rename(ctx.player(), ctx.arg(0)))));
        cmd.addSub(SubCommand.of("disband").playerOnly().executes(ctx -> {
            if (!"confirm".equalsIgnoreCase(ctx.arg(0, ""))) {
                ctx.reply("confirm.disband-command");
                return;
            }
            report(plugin, ctx.player(), svc.disband(ctx.player()));
        }).completes((s, a) -> a.length == 1 ? List.of("confirm") : List.of()));
        // plots: /town plot price <amount|0> | buy | sell | assign <player> | clear
        cmd.addSub(SubCommand.of("plot").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            switch (ctx.arg(0).toLowerCase()) {
                case "price" -> {
                    var cents = ctx.arg(1, "").equals("0") ? java.util.OptionalLong.of(0) : Amounts.parse(ctx.arg(1, ""));
                    report(plugin, p, cents.isEmpty() ? Result.BAD_AMOUNT : svc.setPlotPrice(p, cents.getAsLong()));
                }
                case "buy" -> report(plugin, p, svc.buyPlot(p));
                case "sell" -> report(plugin, p, svc.sellPlot(p));
                case "clear" -> report(plugin, p, svc.assignPlot(p, null));
                case "assign" -> {
                    UUID id = resident(svc, p, ctx.arg(1, ""));
                    report(plugin, p, id == null ? Result.NOT_A_RESIDENT : svc.assignPlot(p, id));
                }
                default -> ctx.reply("error.plot-usage");
            }
        }).completes((s, a) -> a.length == 1 ? List.of("price", "buy", "sell", "assign", "clear") : a.length == 2 && a[0].equalsIgnoreCase("assign") ? residentNames(svc, s) : List.of()));
        // /town admin disband <town> | /town admin tax | /town admin reconcile
        cmd.addSub(SubCommand.of("admin").permission("nexustowns.admin").minArgs(1).executes(ctx -> {
            switch (ctx.arg(0).toLowerCase()) {
                case "tax" -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                    int n = svc.collectTax(System.currentTimeMillis());
                    plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), "info.tax-run", Placeholders.of("count", String.valueOf(n))));
                });
                case "reconcile" -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        var r = svc.reconcile();
                        plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), r.clean() ? "info.books-clean" : "info.books-mismatch",
                                Placeholders.of("books", Amounts.format(r.booksCents()), "account", Amounts.format(r.accountCents()), "open", String.valueOf(r.openIntents()))));
                    } catch (java.sql.SQLException | IllegalStateException e) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), "error.failed"));
                    }
                });
                case "disband" -> {
                    Town t = svc.byName(ctx.arg(1, ""));
                    if (t == null) {
                        ctx.reply("error.unknown-town");
                        return;
                    }
                    svc.disbandTown(t).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), r.key())));
                }
                default -> ctx.reply("error.unknown-town");
            }
        }).completes((s, a) -> a.length == 1 ? List.of("disband", "tax", "reconcile") : a.length == 2 && a[0].equalsIgnoreCase("disband") ? svc.all().stream().map(Town::name).toList() : List.of()));
        plugin.nexus().commands().register(cmd);
    }
}
