package dev.nexus.businesses.command;

import dev.nexus.businesses.Amounts;
import dev.nexus.businesses.Business;
import dev.nexus.businesses.BusinessService;
import dev.nexus.businesses.NexusBusinesses;
import dev.nexus.businesses.Result;
import dev.nexus.businesses.menu.BusinessMenu;
import dev.nexus.businesses.menu.BusinessesMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** /business: menu, create, invite, join, leave, fire, salary, hiring, fund, withdraw, rename, disband, info, list, admin payroll. */
public final class BusinessCommands {

    private BusinessCommands() {
    }

    public static void report(NexusBusinesses plugin, Player p, Result r) {
        Runnable send = () -> plugin.messages().send(p, r.key());
        if (plugin.getServer().isPrimaryThread()) {
            send.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, send);
        }
    }

    public static void report(NexusBusinesses plugin, Player p, CompletableFuture<Result> f) {
        f.thenAccept(r -> report(plugin, p, r));
    }

    private static UUID employee(BusinessService svc, Player actor, String name) {
        Business b = svc.of(actor.getUniqueId());
        if (b == null) {
            return null;
        }
        for (Business.Employee e : b.employees().values()) {
            if (e.name().equalsIgnoreCase(name)) {
                return e.id();
            }
        }
        return null;
    }

    private static List<String> employeeNames(BusinessService svc, org.bukkit.command.CommandSender s) {
        if (!(s instanceof Player p) || svc.of(p.getUniqueId()) == null) {
            return List.of();
        }
        return svc.of(p.getUniqueId()).employees().values().stream().map(Business.Employee::name).toList();
    }

    public static void registerAll(NexusBusinesses plugin) {
        MessageBundle msg = plugin.messages();
        BusinessService svc = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "business", "business", List.of("biz", "company"), "nexusbusinesses.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            } else if (svc.of(ctx.player().getUniqueId()) == null) {
                new BusinessesMenu(plugin).open(ctx.player());
            } else {
                new BusinessMenu(plugin).open(ctx.player());
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            if (ctx.isPlayer()) {
                new BusinessesMenu(plugin).open(ctx.player());
                return;
            }
            for (Business b : svc.all()) {
                msg.send(ctx.sender(), "info.list-line", Placeholders.of("business", b.name(), "employees", String.valueOf(b.employees().size()), "owner", b.ownerName()));
            }
        }));
        cmd.addSub(SubCommand.of("info").executes(ctx -> {
            Business b = ctx.size() > 0 ? svc.byName(ctx.joined(0)) : ctx.isPlayer() ? svc.of(ctx.player().getUniqueId()) : null;
            if (b == null) {
                ctx.reply("error.not-in-business");
                return;
            }
            svc.balance(b).thenAccept(bal -> plugin.getServer().getScheduler().runTask(plugin, () -> ctx.reply("info.business", Placeholders.create().add("business", b.name())
                    .add("owner", b.ownerName()).add("employees", String.valueOf(b.employees().size())).add("balance", Amounts.format(bal))
                    .add("turnover", Amounts.format(b.turnoverCents())))));
        }));
        cmd.addSub(SubCommand.of("create").playerOnly().minArgs(1).executes(ctx -> report(plugin, ctx.player(), svc.create(ctx.player(), ctx.joined(0)))));
        cmd.addSub(SubCommand.of("invite").playerOnly().minArgs(1).executes(ctx -> {
            var target = ctx.onlinePlayerArg(0);
            if (target.isEmpty()) {
                ctx.reply("error.no-player");
                return;
            }
            Result r = svc.invitePlayer(ctx.player(), target.get());
            report(plugin, ctx.player(), r);
            if (r == Result.OK) {
                msg.send(target.get(), "info.invited", Placeholders.of("business", svc.of(ctx.player().getUniqueId()).name()));
            }
        }));
        cmd.addSub(SubCommand.of("join").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.join(ctx.player(), ctx.size() > 0 ? ctx.joined(0) : null)))
                .completes((s, a) -> a.length == 1 ? svc.all().stream().map(Business::name).toList() : List.of()));
        cmd.addSub(SubCommand.of("leave").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.leave(ctx.player()))));
        cmd.addSub(SubCommand.of("fire").playerOnly().minArgs(1).executes(ctx -> {
            UUID id = employee(svc, ctx.player(), ctx.arg(0));
            report(plugin, ctx.player(), id == null ? Result.NOT_AN_EMPLOYEE : svc.fire(ctx.player(), id));
        }).completes((s, a) -> a.length == 1 ? employeeNames(svc, s) : List.of()));
        cmd.addSub(SubCommand.of("salary").playerOnly().minArgs(2).executes(ctx -> {
            UUID id = employee(svc, ctx.player(), ctx.arg(0));
            OptionalLong cents = ctx.arg(1).equals("0") ? OptionalLong.of(0) : Amounts.parse(ctx.arg(1));
            if (id == null) {
                report(plugin, ctx.player(), Result.NOT_AN_EMPLOYEE);
            } else if (cents.isEmpty()) {
                report(plugin, ctx.player(), Result.BAD_AMOUNT);
            } else {
                report(plugin, ctx.player(), svc.setSalary(ctx.player(), id, cents.getAsLong()));
            }
        }).completes((s, a) -> a.length == 1 ? employeeNames(svc, s) : List.of()));
        cmd.addSub(SubCommand.of("hiring").playerOnly().minArgs(1).executes(ctx ->
                report(plugin, ctx.player(), svc.setHiring(ctx.player(), ctx.arg(0).equalsIgnoreCase("on")))).completes((s, a) -> a.length == 1 ? List.of("on", "off") : List.of()));
        cmd.addSub(SubCommand.of("fund").playerOnly().minArgs(1).executes(ctx -> {
            var cents = Amounts.parse(ctx.arg(0));
            report(plugin, ctx.player(), cents.isEmpty() ? CompletableFuture.completedFuture(Result.BAD_AMOUNT) : svc.fund(ctx.player(), cents.getAsLong()));
        }));
        cmd.addSub(SubCommand.of("withdraw").playerOnly().minArgs(1).executes(ctx -> {
            var cents = Amounts.parse(ctx.arg(0));
            report(plugin, ctx.player(), cents.isEmpty() ? CompletableFuture.completedFuture(Result.BAD_AMOUNT) : svc.withdraw(ctx.player(), cents.getAsLong()));
        }));
        cmd.addSub(SubCommand.of("rename").playerOnly().minArgs(1).executes(ctx -> report(plugin, ctx.player(), svc.rename(ctx.player(), ctx.joined(0)))));
        cmd.addSub(SubCommand.of("disband").playerOnly().executes(ctx -> {
            if (!"confirm".equalsIgnoreCase(ctx.arg(0, ""))) {
                ctx.reply("confirm.disband-command");
                return;
            }
            report(plugin, ctx.player(), svc.disband(ctx.player()));
        }).completes((s, a) -> a.length == 1 ? List.of("confirm") : List.of()));
        cmd.addSub(SubCommand.of("payroll").permission("nexusbusinesses.admin").executes(ctx ->
                plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                    int n = svc.runPayroll(System.currentTimeMillis());
                    plugin.getServer().getScheduler().runTask(plugin, () -> ctx.reply("info.payroll", Placeholders.of("count", String.valueOf(n))));
                })));
        plugin.nexus().commands().register(cmd);
    }
}
