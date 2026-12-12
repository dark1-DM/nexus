package dev.nexus.reputation.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.reputation.NexusReputation;
import dev.nexus.reputation.ReputationService;
import dev.nexus.reputation.menu.TopMenu;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /rep: show, like, dislike, unrate, top, reviews. */
public final class RepCommands {

    private RepCommands() {
    }

    public static void registerAll(NexusReputation plugin) {
        MessageBundle msg = plugin.messages();
        ReputationService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "rep", "rep", List.of("reputation"), "nexusreputation.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.fallback(ctx -> {
            if (ctx.args().length == 0) {
                if (ctx.isPlayer()) {
                    show(plugin, ctx.player(), ctx.player().getUniqueId(), ctx.player().getName());
                } else {
                    cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                }
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> show(plugin, ctx.sender(), uuid, name));
        }, (s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
        cmd.addSub(SubCommand.of("like").aliases("+").playerOnly().minArgs(1).executes(ctx -> rate(plugin, ctx, 1))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("dislike").aliases("-").playerOnly().minArgs(1).executes(ctx -> rate(plugin, ctx, -1))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("unrate").playerOnly().minArgs(1).executes(ctx -> PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                service.store().removeRating(ctx.player().getUniqueId(), uuid).thenAccept(ok -> run(plugin, () -> msg.send(ctx.player(), ok ? "done.removed" : "error.no-rating"))))));
        cmd.addSub(SubCommand.of("top").executes(ctx -> {
            if (ctx.isPlayer()) {
                new TopMenu(plugin).open(ctx.player());
            }
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusreputation.admin").executes(ctx -> {
            plugin.reload();
            ctx.reply("info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void rate(NexusReputation plugin, dev.nexus.core.command.CommandContext ctx, int value) {
        String comment = ctx.args().length > 1 ? String.join(" ", Arrays.copyOfRange(ctx.args(), 1, ctx.args().length)) : "";
        PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                plugin.service().rate(ctx.player(), uuid, value, comment).thenAccept(o -> run(plugin, () -> {
                    Player p = ctx.player();
                    if (!p.isOnline()) {
                        return;
                    }
                    String key = o.result() == ReputationService.Result.OK ? (value > 0 ? "done.liked" : "done.disliked")
                            : "error." + o.result().name().toLowerCase(Locale.ROOT).replace('_', '-');
                    long wait = Math.max(0, o.retryAtMs() - System.currentTimeMillis());
                    plugin.messages().send(p, key, Placeholders.of("player", name, "hours", String.valueOf((wait + 3_599_999) / 3_600_000)));
                })));
    }

    private static void show(NexusReputation plugin, org.bukkit.command.CommandSender to, UUID uuid, String name) {
        ReputationService service = plugin.service();
        service.score(uuid).thenCombine(service.store().counts(uuid), (score, c) -> new int[]{score, c[0], c[1], c[2]}).thenAccept(a -> run(plugin, () ->
                plugin.messages().send(to, "show", Placeholders.create().add("player", name).add("score", String.valueOf(a[0])).add("level", service.level(a[0]))
                        .add("likes", String.valueOf(a[1])).add("dislikes", String.valueOf(a[2])).add("deals", String.valueOf(a[3])))));
    }

    private static void run(NexusReputation plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
