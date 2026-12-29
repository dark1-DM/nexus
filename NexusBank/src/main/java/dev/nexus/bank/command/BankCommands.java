package dev.nexus.bank.command;

import dev.nexus.bank.Amounts;
import dev.nexus.bank.BankService;
import dev.nexus.bank.NexusBank;
import dev.nexus.bank.menu.BankMenu;
import dev.nexus.bank.menu.HistoryMenu;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/** /bank: menu, balance, deposit, withdraw, send, history; admin: reconcile, interest, reload. */
public final class BankCommands {

    private BankCommands() {
    }

    public static void registerAll(NexusBank plugin) {
        MessageBundle msg = plugin.messages();
        BankService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "bank", "bank", List.of("savings"), "nexusbank.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new BankMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("balance").aliases("bal").playerOnly().executes(ctx -> service.balance(ctx.player().getUniqueId()).thenAccept(v ->
                main(plugin, () -> msg.send(ctx.player(), "balance", Placeholders.of("amount", Amounts.format(v)))))));
        cmd.addSub(SubCommand.of("deposit").playerOnly().minArgs(1).executes(ctx -> {
            OptionalLong cents = ctx.arg(0).equalsIgnoreCase("all") ? OptionalLong.of(wallet(plugin, ctx.player())) : Amounts.parse(ctx.arg(0));
            if (cents.isEmpty() || cents.getAsLong() <= 0) {
                ctx.reply("error.amount");
                return;
            }
            service.deposit(ctx.player(), cents.getAsLong()).thenAccept(r -> main(plugin, () -> report(plugin, ctx.player(), r, cents.getAsLong(), "deposited")));
        }));
        cmd.addSub(SubCommand.of("withdraw").playerOnly().minArgs(1).executes(ctx -> {
            if (ctx.arg(0).equalsIgnoreCase("all")) {
                service.balance(ctx.player().getUniqueId()).thenCompose(v -> service.withdraw(ctx.player(), v).thenAccept(r ->
                        main(plugin, () -> report(plugin, ctx.player(), r, v, "withdrawn"))));
                return;
            }
            OptionalLong cents = Amounts.parse(ctx.arg(0));
            if (cents.isEmpty()) {
                ctx.reply("error.amount");
                return;
            }
            service.withdraw(ctx.player(), cents.getAsLong()).thenAccept(r -> main(plugin, () -> report(plugin, ctx.player(), r, cents.getAsLong(), "withdrawn")));
        }));
        cmd.addSub(SubCommand.of("send").playerOnly().minArgs(2).executes(ctx -> {
            OptionalLong cents = Amounts.parse(ctx.arg(1));
            if (cents.isEmpty()) {
                ctx.reply("error.amount");
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                    service.send(ctx.player(), plugin.getServer().getOfflinePlayer(uuid), cents.getAsLong()).thenAccept(r -> main(plugin, () -> {
                        report(plugin, ctx.player(), r, cents.getAsLong(), "sent");
                        Player target = plugin.getServer().getPlayer(uuid);
                        if (r == BankService.Result.OK && target != null) {
                            msg.send(target, "received", Placeholders.of("amount", Amounts.format(cents.getAsLong()), "player", ctx.player().getName()));
                        }
                    })));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("history").playerOnly().executes(ctx -> new HistoryMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("reconcile").permission("nexusbank.admin.reconcile").executes(ctx -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var r = service.reconcile();
                main(plugin, () -> ctx.reply(r.clean() ? "admin.clean" : "admin.mismatch", Placeholders.of("accounts", Amounts.format(r.accountsCents()),
                        "vault", Amounts.format(r.vaultCents()), "open", String.valueOf(r.openIntents()))));
            } catch (SQLException | IllegalStateException e) {
                main(plugin, () -> ctx.reply("error.failed"));
            }
        })));
        cmd.addSub(SubCommand.of("interest").permission("nexusbank.admin.interest").executes(ctx -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            long paid = service.payInterest(System.currentTimeMillis());
            main(plugin, () -> ctx.reply("admin.interest", Placeholders.of("amount", Amounts.format(paid))));
        })));
        cmd.addSub(SubCommand.of("reload").permission("nexusbank.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    /** The wallet of the player in cents (rounded down). */
    public static long wallet(NexusBank plugin, Player p) {
        return (long) Math.floor(plugin.nexus().economy().getBalance(p) * 100 + 1e-6);
    }

    public static void report(NexusBank plugin, Player p, BankService.Result r, long cents, String verb) {
        if (!p.isOnline()) {
            return;
        }
        String key = r == BankService.Result.OK ? "done." + verb : "error." + r.name().toLowerCase(Locale.ROOT).replace('_', '-');
        plugin.messages().send(p, key, Placeholders.of("amount", Amounts.format(cents)));
    }

    private static void main(NexusBank plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
