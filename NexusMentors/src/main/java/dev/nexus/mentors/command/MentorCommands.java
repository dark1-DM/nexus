package dev.nexus.mentors.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mentors.MentorService;
import dev.nexus.mentors.NexusMentors;
import dev.nexus.mentors.Pair;
import dev.nexus.mentors.menu.BrowserMenu;
import dev.nexus.mentors.menu.MentorMenu;
import dev.nexus.mentors.menu.QueueMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** /mentor: menu, apply, request, cancel, queue, browse, accept, stop, chat, report, status, toggle; staff: approve, revoke, pending, reload. */
public final class MentorCommands {

    private MentorCommands() {
    }

    public static void registerAll(NexusMentors plugin) {
        MessageBundle msg = plugin.messages();
        MentorService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "mentor", "mentor", List.of("mentors", "mc"), "nexusmentors.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new MentorMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("apply").playerOnly().executes(ctx -> service.apply(ctx.player()).thenAccept(r -> reply(plugin, ctx.player(), r, null))));
        cmd.addSub(SubCommand.of("request").playerOnly().executes(ctx -> service.request(ctx.player()).thenAccept(r -> reply(plugin, ctx.player(), r, null))));
        cmd.addSub(SubCommand.of("cancel").playerOnly().executes(ctx -> service.cancelRequest(ctx.player()).thenAccept(r -> reply(plugin, ctx.player(), r, null))));
        cmd.addSub(SubCommand.of("queue").playerOnly().permission("nexusmentors.mentor").executes(ctx -> new QueueMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("browse").playerOnly().executes(ctx -> new BrowserMenu(plugin).open(ctx.player())));
        cmd.addSub(player("accept", plugin, true, (ctx, id, name) -> service.accept(ctx.player(), id).thenAccept(r -> reply(plugin, ctx.player(), r, name))));
        cmd.addSub(SubCommand.of("stop").playerOnly().executes(ctx -> {
            if (ctx.size() == 0) {
                service.stop(ctx.player(), null).thenAccept(r -> main(plugin, () -> msg.send(ctx.player(), r == MentorService.Result.OK ? "info.you-ended" : "result." + MentorService.name(r))));
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, n) -> service.stop(ctx.player(), uuid).thenAccept(r ->
                    main(plugin, () -> msg.send(ctx.player(), r == MentorService.Result.OK ? "info.you-ended" : "result." + MentorService.name(r)))));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("chat").playerOnly().minArgs(1).executes(ctx -> msg.send(ctx.player(), "result." + MentorService.name(service.chat(ctx.player(), ctx.joined(0))))));
        cmd.addSub(SubCommand.of("report").playerOnly().minArgs(1).executes(ctx -> service.report(ctx.player(), ctx.joined(0)).thenAccept(r ->
                main(plugin, () -> msg.send(ctx.player(), r == MentorService.Result.OK ? "info.reported" : "result." + MentorService.name(r))))));
        cmd.addSub(SubCommand.of("toggle").playerOnly().permission("nexusmentors.mentor").executes(ctx -> service.toggleAccepting(ctx.player()).thenAccept(now ->
                main(plugin, () -> msg.send(ctx.player(), now ? "info.accepting-on" : "info.accepting-off")))));
        cmd.addSub(SubCommand.of("status").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            Pair mine = service.pairOfMentee(p.getUniqueId()).orElse(null);
            if (mine != null) {
                msg.send(p, "status.mentee", Placeholders.of("player", mine.mentorName()));
                return;
            }
            List<Pair> list = service.pairsOfMentor(p.getUniqueId());
            if (list.isEmpty()) {
                msg.send(p, "status.none");
            }
            for (Pair pr : list) {
                msg.send(p, "status.mentor", Placeholders.of("player", pr.menteeName()));
            }
        }));
        cmd.addSub(player("approve", plugin, false, (ctx, id, name) -> service.setMentorState(id, name, true).thenAccept(r ->
                main(plugin, () -> msg.send(ctx.sender(), "staff.approved", Placeholders.of("player", name))))).permission("nexusmentors.staff"));
        cmd.addSub(player("revoke", plugin, false, (ctx, id, name) -> service.setMentorState(id, name, false).thenAccept(r ->
                main(plugin, () -> msg.send(ctx.sender(), r == MentorService.Result.OK ? "staff.revoked" : "result." + MentorService.name(r), Placeholders.of("player", name))))).permission("nexusmentors.staff"));
        cmd.addSub(SubCommand.of("pending").permission("nexusmentors.staff").executes(ctx -> service.store().profiles("PENDING").thenAccept(list -> main(plugin, () -> {
            if (list.isEmpty()) {
                msg.send(ctx.sender(), "staff.none-pending");
            }
            for (var pr : list) {
                msg.send(ctx.sender(), "staff.pending-line", Placeholders.of("player", pr.name()));
            }
        }))));
        cmd.addSub(SubCommand.of("reload").permission("nexusmentors.admin").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private interface Action {
        CompletableFuture<?> run(CommandContext ctx, UUID id, String name);
    }

    private static SubCommand player(String name, NexusMentors plugin, boolean playerOnly, Action action) {
        SubCommand s = SubCommand.of(name).minArgs(1);
        if (playerOnly) {
            s = s.playerOnly();
        }
        return s.executes(ctx -> PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, n) -> action.run(ctx, uuid, n)))
                .completes((x, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
    }

    private static void reply(NexusMentors plugin, Player p, MentorService.Result r, String name) {
        main(plugin, () -> plugin.messages().send(p, "result." + MentorService.name(r), Placeholders.of("player", name == null ? "" : name)));
    }

    private static void main(NexusMentors plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
