package dev.nexus.friends.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.friends.FriendService;
import dev.nexus.friends.NexusFriends;
import dev.nexus.friends.menu.FriendsMenu;

import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/** /friends: menu, add, accept, deny, remove, list, requests, block, unblock, blocks, toggle, reload. */
public final class FriendCommands {

    private FriendCommands() {
    }

    public static void registerAll(NexusFriends plugin) {
        MessageBundle msg = plugin.messages();
        FriendService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "friends", "friends", List.of("friend", "fl"), "nexusfriends.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new FriendsMenu(plugin, FriendsMenu.Mode.FRIENDS).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(player("add", plugin, (ctx, t) -> service.request(ctx.player(), t.id(), t.name()).thenAccept(r ->
                main(plugin, () -> msg.send(ctx.player(), "result." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("player", t.name()))))));
        cmd.addSub(player("accept", plugin, (ctx, t) -> service.accept(ctx.player(), t.id(), t.name()).thenAccept(r ->
                main(plugin, () -> msg.send(ctx.player(), "result." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("player", t.name()))))));
        cmd.addSub(player("deny", plugin, (ctx, t) -> service.deny(ctx.player().getUniqueId(), t.id()).thenAccept(ok ->
                main(plugin, () -> msg.send(ctx.player(), ok ? "info.denied" : "result.not-found", Placeholders.of("player", t.name()))))));
        cmd.addSub(player("remove", plugin, (ctx, t) -> service.remove(ctx.player().getUniqueId(), t.id()).thenRun(() ->
                main(plugin, () -> msg.send(ctx.player(), "info.removed", Placeholders.of("player", t.name()))))));
        cmd.addSub(player("block", plugin, (ctx, t) -> {
            if (t.id().equals(ctx.player().getUniqueId())) {
                msg.send(ctx.player(), "result.self");
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            return service.block(ctx.player().getUniqueId(), t.id(), t.name()).thenRun(() ->
                    main(plugin, () -> msg.send(ctx.player(), "info.blocked", Placeholders.of("player", t.name()))));
        }));
        cmd.addSub(player("unblock", plugin, (ctx, t) -> service.unblock(ctx.player().getUniqueId(), t.id()).thenRun(() ->
                main(plugin, () -> msg.send(ctx.player(), "info.unblocked", Placeholders.of("player", t.name()))))));
        cmd.addSub(SubCommand.of("list").playerOnly().executes(ctx -> new FriendsMenu(plugin, FriendsMenu.Mode.FRIENDS).open(ctx.player())));
        cmd.addSub(SubCommand.of("requests").playerOnly().executes(ctx -> new FriendsMenu(plugin, FriendsMenu.Mode.REQUESTS).open(ctx.player())));
        cmd.addSub(SubCommand.of("blocks").playerOnly().executes(ctx -> new FriendsMenu(plugin, FriendsMenu.Mode.BLOCKS).open(ctx.player())));
        cmd.addSub(SubCommand.of("toggle").playerOnly().executes(ctx -> {
            boolean off = !service.requestsOff(ctx.player().getUniqueId());
            service.setRequestsOff(ctx.player().getUniqueId(), off);
            msg.send(ctx.player(), off ? "info.requests-off" : "info.requests-on");
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusfriends.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private record Target(java.util.UUID id, String name) {
    }

    private interface Action {
        java.util.concurrent.CompletableFuture<?> run(CommandContext ctx, Target t);
    }

    private static SubCommand player(String name, NexusFriends plugin, Action action) {
        return SubCommand.of(name).playerOnly().minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, n) -> action.run(ctx, new Target(uuid, n))))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
    }

    private static void main(NexusFriends plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
