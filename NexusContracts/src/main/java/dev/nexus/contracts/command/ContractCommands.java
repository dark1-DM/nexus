package dev.nexus.contracts.command;

import dev.nexus.contracts.Amounts;
import dev.nexus.contracts.Contract;
import dev.nexus.contracts.ContractService;
import dev.nexus.contracts.NexusContracts;
import dev.nexus.contracts.menu.BoardMenu;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.UUID;

/** /contract: board, commission, deliver, bounty, fulfill, cancel, mine, collect; admin: reconcile, reload. */
public final class ContractCommands {

    private ContractCommands() {
    }

    public static void registerAll(NexusContracts plugin) {
        MessageBundle msg = plugin.messages();
        ContractService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "contract", "contract", List.of("contracts", "ct"), "nexuscontracts.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new BoardMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("commission").playerOnly().minArgs(2).executes(ctx -> item(plugin, ctx, Contract.Type.COMMISSION, null, null, 0)));
        cmd.addSub(SubCommand.of("deliver").playerOnly().minArgs(3).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> item(plugin, ctx, Contract.Type.DELIVERY, uuid, name, 1)))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("bounty").playerOnly().minArgs(2).executes(ctx -> {
            OptionalLong cents = Amounts.parse(ctx.arg(1));
            if (cents.isEmpty()) {
                ctx.reply("error.amount");
                return;
            }
            int days = ctx.args().length > 2 ? num(ctx.arg(2), service.settings().defaultDays()) : service.settings().defaultDays();
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                    service.create(ctx.player(), Contract.Type.BOUNTY, uuid, name, null, 0, cents.getAsLong(), days).thenAccept(r -> run(plugin, () -> report(plugin, ctx.player(), r, cents.getAsLong()))));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("fulfill").playerOnly().minArgs(1).executes(ctx -> {
            long id = id(ctx.arg(0));
            if (id < 0) {
                ctx.reply("error.id");
                return;
            }
            fulfill(plugin, ctx.player(), id);
        }));
        cmd.addSub(SubCommand.of("cancel").playerOnly().minArgs(1).executes(ctx -> {
            long id = id(ctx.arg(0));
            if (id < 0) {
                ctx.reply("error.id");
                return;
            }
            service.cancel(ctx.player().getUniqueId(), ctx.player().hasPermission("nexuscontracts.admin.cancel"), id).thenAccept(r -> run(plugin, () -> report(plugin, ctx.player(), r, 0)));
        }));
        cmd.addSub(SubCommand.of("mine").playerOnly().executes(ctx -> service.store().activeOf(ctx.player().getUniqueId()).thenAccept(list -> run(plugin, () -> {
            if (list.isEmpty()) {
                msg.send(ctx.player(), "info.none");
            }
            for (Contract c : list) {
                msg.send(ctx.player(), "info.line", line(c));
            }
        }))));
        cmd.addSub(SubCommand.of("collect").playerOnly().executes(ctx -> service.collect(ctx.player()).thenAccept(n -> run(plugin, () ->
                msg.send(ctx.player(), n > 0 ? "done.collected" : "info.nothing", Placeholders.of("count", String.valueOf(n)))))));
        cmd.addSub(SubCommand.of("reconcile").permission("nexuscontracts.admin.reconcile").executes(ctx -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var r = service.reconcile();
                run(plugin, () -> ctx.reply(r.clean() ? "admin.clean" : "admin.mismatch", Placeholders.of("held", Amounts.format(r.escrowCents()),
                        "expected", Amounts.format(r.escrowedCents()), "open", String.valueOf(r.openIntents()))));
            } catch (SQLException | IllegalStateException e) {
                run(plugin, () -> ctx.reply("error.failed"));
            }
        })));
        cmd.addSub(SubCommand.of("reload").permission("nexuscontracts.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    public static Placeholders line(Contract c) {
        String what = c.type() == Contract.Type.BOUNTY ? "bounty on " + c.targetName() : c.amount() + "x " + c.item().getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Placeholders.create().add("id", String.valueOf(c.id())).add("type", c.type().name().toLowerCase(Locale.ROOT)).add("what", what)
                .add("reward", Amounts.format(c.rewardCents())).add("creator", c.creatorName());
    }

    /** commission &lt;amount&gt; &lt;reward&gt; [days], or deliver &lt;player&gt; &lt;amount&gt; &lt;reward&gt; [days]; the item in hand is the template. */
    private static void item(NexusContracts plugin, CommandContext ctx, Contract.Type type, UUID target, String targetName, int shift) {
        Player p = ctx.player();
        ItemStack hand = p.getInventory().getItemInMainHand();
        int amount = num(ctx.arg(shift), -1);
        OptionalLong cents = Amounts.parse(ctx.arg(shift + 1));
        if (amount < 1 || cents.isEmpty()) {
            ctx.reply("error.amount");
            return;
        }
        if (hand.getType().isAir() || dev.nexus.menus.LockedItem.is(hand)) {
            ctx.reply("error.hand");
            return;
        }
        int days = ctx.args().length > shift + 2 ? num(ctx.arg(shift + 2), plugin.service().settings().defaultDays()) : plugin.service().settings().defaultDays();
        plugin.service().create(p, type, target, targetName, hand, amount, cents.getAsLong(), days).thenAccept(r -> run(plugin, () -> report(plugin, p, r, cents.getAsLong())));
    }

    /** Takes the items, hands them in, gives them back if the contract could not be completed. */
    public static void fulfill(NexusContracts plugin, Player p, long id) {
        ContractService service = plugin.service();
        service.lookup(id).thenAccept(o -> run(plugin, () -> {
            if (o.isEmpty()) {
                report(plugin, p, ContractService.Result.NOT_FOUND, 0);
                return;
            }
            Contract c = o.get();
            if (c.type() == Contract.Type.BOUNTY || c.state() != Contract.State.OPEN) {
                report(plugin, p, ContractService.Result.NOT_OPEN, 0);
                return;
            }
            if (c.creator().equals(p.getUniqueId())) {
                report(plugin, p, ContractService.Result.SELF, 0);
                return;
            }
            if (!p.getInventory().containsAtLeast(c.item(), c.amount())) {
                report(plugin, p, ContractService.Result.MISSING_ITEMS, 0);
                return;
            }
            var left = p.getInventory().removeItem(c.item().asQuantity(c.amount()));
            if (!left.isEmpty()) {
                int missing = left.values().stream().mapToInt(ItemStack::getAmount).sum();
                if (missing < c.amount()) {
                    give(p, c.item(), c.amount() - missing);
                }
                report(plugin, p, ContractService.Result.MISSING_ITEMS, 0);
                return;
            }
            service.fulfill(p, id).whenComplete((r, t) -> run(plugin, () -> {
                ContractService.Result res = t != null ? ContractService.Result.FAILED : r;
                if (res != ContractService.Result.OK) {
                    give(p, c.item(), c.amount());
                }
                report(plugin, p, res, c.rewardCents());
            }));
        }));
    }

    public static void give(Player p, ItemStack template, int qty) {
        int max = template.getMaxStackSize();
        while (qty > 0) {
            int n = Math.min(qty, max);
            for (ItemStack r : p.getInventory().addItem(template.asQuantity(n)).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), r);
            }
            qty -= n;
        }
    }

    private static int num(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long id(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void report(NexusContracts plugin, Player p, ContractService.Result r, long cents) {
        if (!p.isOnline()) {
            return;
        }
        String key = r == ContractService.Result.OK ? "done.ok" : "error." + r.name().toLowerCase(Locale.ROOT).replace('_', '-');
        plugin.messages().send(p, key, Placeholders.of("amount", Amounts.format(cents)));
    }

    private static void run(NexusContracts plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
