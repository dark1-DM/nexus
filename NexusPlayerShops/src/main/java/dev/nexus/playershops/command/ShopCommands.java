package dev.nexus.playershops.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.playershops.Amounts;
import dev.nexus.playershops.NexusPlayerShops;
import dev.nexus.playershops.ShopService;
import dev.nexus.playershops.menu.ShopMenu;
import dev.nexus.playershops.menu.ShopsMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/** /pshop: browse, open a shop, sell, restock, price, take back, collect, rename, open/close, admin remove. */
public final class ShopCommands {

    private ShopCommands() {
    }

    public static void registerAll(NexusPlayerShops plugin) {
        MessageBundle msg = plugin.messages();
        ShopService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "pshop", "pshop", List.of("playershop", "ps"), "nexusplayershops.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new ShopsMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("open").playerOnly().minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> new ShopMenu(plugin, uuid, name).open(ctx.player())))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("sell").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            OptionalLong cents = Amounts.parse(ctx.arg(0));
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (cents.isEmpty()) {
                ctx.reply("error.amount");
                return;
            }
            int qty = hand.getAmount();
            if (ctx.args().length > 1) {
                try {
                    qty = Integer.parseInt(ctx.arg(1));
                } catch (NumberFormatException e) {
                    ctx.reply("error.amount");
                    return;
                }
            }
            if (hand.getType().isAir() || dev.nexus.menus.LockedItem.is(hand) || qty < 1 || qty > hand.getAmount()) {
                ctx.reply("error.hand");
                return;
            }
            ItemStack template = hand.asOne();
            ShopService.Result pre = service.check(template);
            if (pre != ShopService.Result.OK) {
                report(plugin, p, pre, 0);
                return;
            }
            // take the items first; give them back if the listing is refused
            int taking = qty;
            hand.setAmount(hand.getAmount() - taking);
            p.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
            service.list(p, template, taking, cents.getAsLong()).whenComplete((r, t) -> run(plugin, () -> {
                if (t != null || r != ShopService.Result.OK) {
                    give(p, template, taking);
                }
                report(plugin, p, t != null ? ShopService.Result.FAILED : r, cents.getAsLong());
            }));
        }));
        cmd.addSub(SubCommand.of("restock").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            ItemStack hand = p.getInventory().getItemInMainHand();
            long id = id(ctx.arg(0));
            int qty = hand.getAmount();
            if (id < 0 || hand.getType().isAir() || dev.nexus.menus.LockedItem.is(hand)) {
                ctx.reply("error.hand");
                return;
            }
            ItemStack template = hand.asOne();
            int taking = qty;
            p.getInventory().setItemInMainHand(null);
            service.restock(p, id, hand, taking).whenComplete((r, t) -> run(plugin, () -> {
                if (t != null || r != ShopService.Result.OK) {
                    give(p, template, taking);
                }
                report(plugin, p, t != null ? ShopService.Result.FAILED : r, 0);
            }));
        }));
        cmd.addSub(SubCommand.of("price").playerOnly().minArgs(2).executes(ctx -> {
            OptionalLong cents = Amounts.parse(ctx.arg(1));
            long id = id(ctx.arg(0));
            if (cents.isEmpty() || id < 0) {
                ctx.reply("error.amount");
                return;
            }
            service.price(ctx.player(), id, cents.getAsLong()).thenAccept(r -> run(plugin, () -> report(plugin, ctx.player(), r, cents.getAsLong())));
        }));
        cmd.addSub(SubCommand.of("take").playerOnly().minArgs(1).executes(ctx -> {
            long id = id(ctx.arg(0));
            int qty = 0;
            if (ctx.args().length > 1) {
                try {
                    qty = Integer.parseInt(ctx.arg(1));
                } catch (NumberFormatException e) {
                    qty = 0;
                }
            }
            if (id < 0) {
                ctx.reply("error.amount");
                return;
            }
            service.takeBack(ctx.player(), id, qty, qty == 0).thenAccept(n -> run(plugin, () ->
                    msg.send(ctx.player(), n > 0 ? "done.taken" : "error.not-found", Placeholders.of("count", String.valueOf(n)))));
        }));
        cmd.addSub(SubCommand.of("collect").playerOnly().executes(ctx -> service.collect(ctx.player()).thenAccept(n -> run(plugin, () ->
                msg.send(ctx.player(), n > 0 ? "done.collected" : "info.nothing", Placeholders.of("count", String.valueOf(n)))))));
        cmd.addSub(SubCommand.of("rename").playerOnly().minArgs(1).executes(ctx -> {
            String name = String.join(" ", ctx.args());
            name = name.replaceAll("[<>]", "");
            if (name.length() > 24) {
                name = name.substring(0, 24);
            }
            String finalName = name;
            service.store().rename(ctx.player().getUniqueId(), finalName).thenRun(() -> run(plugin, () -> msg.send(ctx.player(), "done.renamed", Placeholders.of("name", finalName))));
        }));
        cmd.addSub(SubCommand.of("close").playerOnly().executes(ctx -> service.store().setOpen(ctx.player().getUniqueId(), false)
                .thenRun(() -> run(plugin, () -> msg.send(ctx.player(), "done.closed")))));
        cmd.addSub(SubCommand.of("reopen").playerOnly().executes(ctx -> service.store().setOpen(ctx.player().getUniqueId(), true)
                .thenRun(() -> run(plugin, () -> msg.send(ctx.player(), "done.opened")))));
        cmd.addSub(SubCommand.of("mine").playerOnly().executes(ctx -> new ShopMenu(plugin, ctx.player().getUniqueId(), ctx.player().getName()).open(ctx.player())));
        cmd.addSub(SubCommand.of("reload").permission("nexusplayershops.admin").executes(ctx -> {
            plugin.reload();
            ctx.reply("info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static long id(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void give(Player p, ItemStack template, int qty) {
        int max = template.getMaxStackSize();
        while (qty > 0) {
            int n = Math.min(qty, max);
            var rest = p.getInventory().addItem(template.asQuantity(n));
            for (ItemStack r : rest.values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), r);
            }
            qty -= n;
        }
    }

    public static void report(NexusPlayerShops plugin, Player p, ShopService.Result r, long cents) {
        if (!p.isOnline()) {
            return;
        }
        String key = r == ShopService.Result.OK ? "done.ok" : "error." + r.name().toLowerCase(Locale.ROOT).replace('_', '-');
        plugin.messages().send(p, key, Placeholders.of("amount", Amounts.format(cents)));
    }

    private static void run(NexusPlayerShops plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
