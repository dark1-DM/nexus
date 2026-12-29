package dev.nexus.forge.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.forge.ForgeService;
import dev.nexus.forge.ForgeSettings;
import dev.nexus.forge.ForgeState;
import dev.nexus.forge.ItemCodec;
import dev.nexus.forge.NexusForge;
import dev.nexus.forge.menu.ForgeMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /forge: menu, info, upgrade, reforge, socket, extract, salvage, repair, plus admin gem and charm handout and the log. */
public final class ForgeCommands {

    private ForgeCommands() {
    }

    public static void registerAll(NexusForge plugin) {
        MessageBundle msg = plugin.messages();
        ForgeService svc = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "forge", "forge", List.of(), "nexusforge.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new ForgeMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").playerOnly().executes(ctx -> new ForgeMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("info").playerOnly().executes(ctx -> info(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("upgrade").permission("nexusforge.upgrade").playerOnly().executes(ctx ->
                report(plugin, ctx.player(), svc.upgrade(ctx.player(), null, "protect".equalsIgnoreCase(ctx.arg(0, ""))))));
        cmd.addSub(SubCommand.of("reforge").permission("nexusforge.reforge").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.reforge(ctx.player(), null))));
        cmd.addSub(SubCommand.of("socket").permission("nexusforge.use").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.socket(ctx.player(), null))));
        cmd.addSub(SubCommand.of("extract").permission("nexusforge.use").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.extract(ctx.player(), null))));
        cmd.addSub(SubCommand.of("repair").permission("nexusforge.use").playerOnly().executes(ctx -> report(plugin, ctx.player(), svc.repair(ctx.player(), null))));
        cmd.addSub(SubCommand.of("salvage").permission("nexusforge.use").playerOnly().executes(ctx -> {
            if (!"confirm".equalsIgnoreCase(ctx.arg(0, ""))) {
                ctx.reply("salvage-confirm");
                return;
            }
            report(plugin, ctx.player(), svc.salvage(ctx.player(), null));
        }));
        cmd.addSub(SubCommand.of("gem").permission("nexusforge.admin.give").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            ForgeSettings.GemDef gem = svc.settings().gems().get(ctx.arg(1).toLowerCase(Locale.ROOT));
            if (target == null || gem == null) {
                ctx.reply("error.unknown-gem", Placeholders.of("id", ctx.arg(1)));
                return;
            }
            ItemStack stack = svc.gemItem(gem);
            stack.setAmount(ctx.intArg(2, 1, 64).orElse(1));
            target.getInventory().addItem(stack).values().forEach(r -> target.getWorld().dropItemNaturally(target.getLocation(), r));
            ctx.reply("done.gem", Placeholders.create().add("gem", gem.name()).add("player", target.getName()));
        }).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : a.length == 2 ? svc.settings().gems().keySet().stream().filter(g -> g.startsWith(a[1].toLowerCase(Locale.ROOT))).toList() : List.of()));
        cmd.addSub(SubCommand.of("charm").permission("nexusforge.admin.give").minArgs(1).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            ItemStack stack = svc.charmItem();
            stack.setAmount(ctx.intArg(1, 1, 64).orElse(1));
            target.getInventory().addItem(stack).values().forEach(r -> target.getWorld().dropItemNaturally(target.getLocation(), r));
            ctx.reply("done.charm", Placeholders.of("player", target.getName()));
        }).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("log").permission("nexusforge.admin.log").minArgs(1).executes(ctx -> PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                svc.store().recent(uuid, 10).thenAccept(rows -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (rows.isEmpty()) {
                        msg.send(ctx.sender(), "log-empty", Placeholders.of("player", name));
                    }
                    for (var r : rows) {
                        msg.send(ctx.sender(), "log-line", Placeholders.create().add("action", r.action()).add("item", r.item().toLowerCase(Locale.ROOT))
                                .add("from", r.from()).add("to", r.to()).add("outcome", r.outcome()).add("chance", String.format(Locale.ROOT, "%.0f", r.chance())));
                    }
                })))).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusforge.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void info(NexusForge plugin, Player p) {
        ForgeService svc = plugin.service();
        ItemStack held = p.getInventory().getItemInMainHand();
        if (!svc.forgeable(held)) {
            plugin.messages().send(p, "result.not_forgeable");
            return;
        }
        ForgeState st = svc.state(held);
        if (!st.appraised()) {
            plugin.messages().send(p, "info-unappraised");
            return;
        }
        ForgeSettings s = svc.settings();
        ForgeSettings.Quality q = s.quality(st.quality());
        StringBuilder bonus = new StringBuilder();
        for (Map.Entry<org.bukkit.attribute.Attribute, Double> e : svc.codec().totals(held).entrySet()) {
            bonus.append(bonus.isEmpty() ? "" : ", ").append('+').append(ItemCodec.fmt(e.getValue())).append(' ').append(ItemCodec.pretty(e.getKey()).toLowerCase(Locale.ROOT));
        }
        plugin.messages().send(p, "info", Placeholders.create().parsed("quality", q.color() + q.name()).add("level", st.level()).add("max", s.maxLevel())
                .add("sockets", st.sockets()).add("free", st.freeSockets()).add("bonus", bonus.isEmpty() ? "none" : bonus.toString()));
    }

    /** Tells the player what an attempt did. */
    public static void report(NexusForge plugin, Player p, ForgeService.Attempt a) {
        plugin.messages().send(p, "result." + a.outcome().name().toLowerCase(Locale.ROOT), Placeholders.create().add("level", a.level())
                .add("chance", String.format(Locale.ROOT, "%.0f", a.chance())).add("cost", ItemCodec.fmt(a.cost())));
        plugin.nexus().sounds().play(p, a.outcome() == ForgeService.Outcome.SUCCESS ? "success" : a.ok() ? "click" : "error");
    }
}
