package dev.nexus.talents.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.talents.NexusTalents;
import dev.nexus.talents.TalentService;
import dev.nexus.talents.Tree;
import dev.nexus.talents.menu.TreeMenu;
import dev.nexus.talents.menu.TreesMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /talents: menu, tree, points, spend, respec; staff: grant, take, reset, reload. */
public final class TalentCommands {

    private TalentCommands() {
    }

    public static void registerAll(NexusTalents plugin) {
        MessageBundle msg = plugin.messages();
        TalentService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "talents", "talents", List.of("talent", "tree"), "nexustalents.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new TreesMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("tree").playerOnly().minArgs(1).executes(ctx -> service.tree(ctx.arg(0)).ifPresentOrElse(
                t -> new TreeMenu(plugin, t, null).open(ctx.player()), () -> msg.send(ctx.player(), "spend.no-tree")))
                .completes((s, args) -> args.length == 1 ? service.trees().stream().map(Tree::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("points").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            for (Tree t : service.trees()) {
                msg.send(p, "points.line", Placeholders.of("tree", t.name(), "pool", t.pool(), "points", service.points(p.getUniqueId(), t.pool())));
            }
        }));
        cmd.addSub(SubCommand.of("spend").playerOnly().minArgs(2).executes(ctx -> service.spend(ctx.player(), ctx.arg(0), ctx.arg(1)).thenAccept(r ->
                plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.player(), "spend." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("name", ctx.arg(1), "cost", "")))))
                .completes((s, args) -> args.length == 1 ? service.trees().stream().map(Tree::id).toList()
                        : args.length == 2 ? service.tree(args[0]).map(t -> t.nodes().stream().map(Tree.Node::id).toList()).orElse(List.of()) : List.of()));
        cmd.addSub(SubCommand.of("respec").playerOnly().executes(ctx -> {
            String tree = ctx.size() > 0 ? ctx.arg(0) : null;
            service.respec(ctx.player(), tree, ctx.player().hasPermission("nexustalents.admin.bypass")).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    msg.send(ctx.player(), "respec." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("tree", tree == null ? "all" : tree))));
        }).completes((s, args) -> args.length == 1 ? service.trees().stream().map(Tree::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("grant").permission("nexustalents.admin.players").minArgs(2).executes(ctx -> {
            var amount = ctx.intArg(1, -100000, 100000);
            if (amount.isEmpty()) {
                msg.send(ctx.sender(), "error.number");
                return;
            }
            String pool = ctx.size() > 2 ? ctx.arg(2) : "talent";
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> service.grant(uuid, pool, amount.getAsInt()).thenAccept(now ->
                    plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), "points.granted", Placeholders.of("player", name, "pool", pool, "points", now)))));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("reset").permission("nexustalents.admin.players").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                msg.send(ctx.sender(), "error.offline");
                return;
            }
            service.respec(target, ctx.size() > 1 ? ctx.arg(1) : null, true).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    msg.send(ctx.sender(), "points.reset", Placeholders.of("player", target.getName(), "result", r.name().toLowerCase(Locale.ROOT)))));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexustalents.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }
}
