package dev.nexus.votes.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.votes.NexusVotes;
import dev.nexus.votes.Vote;
import dev.nexus.votes.VoteService;
import dev.nexus.votes.VoteSettings;
import dev.nexus.votes.menu.VoteMenu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;

import java.util.List;
import java.util.UUID;

/** /vote: menu, links, stats, top, and for staff test (a vote that goes through the queue) and queue. */
public final class VoteCommands {

    private VoteCommands() {
    }

    public static void registerAll(NexusVotes plugin) {
        MessageBundle msg = plugin.messages();
        VoteService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "vote", "vote", List.of("votes"), "nexusvotes.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new VoteMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("links").executes(ctx -> {
            msg.send(ctx.sender(), "links.header");
            for (VoteSettings.Site s : service.settings().sites()) {
                Placeholders ph = Placeholders.of("site", s.name(), "url", s.url());
                ctx.sender().sendMessage(msg.get("link", ph).clickEvent(ClickEvent.openUrl(s.url())));
            }
        }));
        cmd.addSub(SubCommand.of("streak").playerOnly().executes(ctx -> {
            UUID id = ctx.player().getUniqueId();
            int streak = service.streak(id);
            int next = service.settings().streakMilestones().stream().filter(m -> m > streak).findFirst().orElse(0);
            msg.send(ctx.player(), next == 0 ? "streak.plain" : "streak.next", Placeholders.of("streak", streak, "next", next));
        }));
        cmd.addSub(SubCommand.of("stats").executes(ctx -> {
            if (ctx.size() == 0) {
                if (!ctx.isPlayer()) {
                    msg.send(ctx.sender(), "error.player-only");
                    return;
                }
                UUID id = ctx.player().getUniqueId();
                msg.send(ctx.sender(), "stats.self", Placeholders.of("total", service.total(id), "month", service.monthly(id), "streak", service.streak(id)));
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> service.store().stats(uuid).thenAccept(o -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    msg.send(ctx.sender(), "stats.other", Placeholders.of("player", name, "total", o.map(s -> s.total()).orElse(0), "month", o.map(s -> s.monthKey().equals(service.currentMonth()) ? s.monthCount() : 0).orElse(0))))));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("top").executes(ctx -> service.store().top(service.currentMonth(), 10).thenAccept(list -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            msg.send(ctx.sender(), "top.header", Placeholders.of("month", service.currentMonth()));
            int i = 1;
            for (var s : list) {
                msg.send(ctx.sender(), "top.line", Placeholders.of("rank", i++, "player", s.name(), "votes", s.monthCount()));
            }
            if (list.isEmpty()) {
                msg.send(ctx.sender(), "top.empty");
            }
        }))));
        cmd.addSub(SubCommand.of("test").permission("nexusvotes.admin.test").minArgs(1).executes(ctx -> {
            String name = ctx.arg(0);
            String site = ctx.arg(1, "test");
            service.ingest(Vote.of(name, site, "", service.now() - 1)).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    msg.send(ctx.sender(), "admin.test", Placeholders.of("player", name, "result", r.name().toLowerCase()))));
        }).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("queue").permission("nexusvotes.admin.queue").executes(ctx -> service.store().queuedTotal().thenAccept(n -> plugin.getServer().getScheduler().runTask(plugin, () ->
                msg.send(ctx.sender(), "admin.queue", Placeholders.of("count", n))))));
        cmd.addSub(SubCommand.of("reload").permission("nexusvotes.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }
}
