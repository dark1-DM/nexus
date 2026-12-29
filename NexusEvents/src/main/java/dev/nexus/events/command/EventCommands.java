package dev.nexus.events.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.events.EventDef;
import dev.nexus.events.EventService;
import dev.nexus.events.NexusEvents;
import dev.nexus.events.menu.BoardMenu;
import dev.nexus.events.menu.EditorListMenu;
import dev.nexus.events.menu.EventsMenu;

import java.sql.SQLException;
import java.util.List;

/** /event: menu, list, top, admin start, stop, reload. */
public final class EventCommands {

    private EventCommands() {
    }

    public static void registerAll(NexusEvents plugin) {
        MessageBundle msg = plugin.messages();
        EventService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "event", "event", List.of("events", "comp"), "nexusevents.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new EventsMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            for (EventDef d : service.defs()) {
                var l = service.running(d.id());
                msg.send(ctx.sender(), l != null ? "list.running" : "list.idle", Placeholders.of("event", d.name(), "id", d.id(), "left", l == null ? "" : minutes(l.endsAt - System.currentTimeMillis())));
            }
        }));
        cmd.addSub(SubCommand.of("top").minArgs(1).executes(ctx -> {
            EventDef d = service.def(ctx.arg(0));
            if (d == null) {
                ctx.reply("error.unknown");
                return;
            }
            if (ctx.isPlayer()) {
                new BoardMenu(plugin, d.id()).open(ctx.player());
                return;
            }
            var l = service.running(d.id());
            if (l == null) {
                ctx.reply("error.not-running");
                return;
            }
            int i = 1;
            for (var s : service.standings(l, 10)) {
                msg.send(ctx.sender(), "top.line", Placeholders.of("position", String.valueOf(i++), "player", s.name(), "score", String.valueOf(s.score())));
            }
        }).completes((s, args) -> args.length == 1 ? service.defs().stream().map(EventDef::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("start").permission("nexusevents.admin").minArgs(1).executes(ctx -> {
            EventDef d = service.def(ctx.arg(0));
            if (d == null) {
                ctx.reply("error.unknown");
                return;
            }
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    boolean ok = service.start(d, System.currentTimeMillis()) != null;
                    plugin.getServer().getScheduler().runTask(plugin, () -> ctx.reply(ok ? "admin.started" : "error.already-running"));
                } catch (SQLException e) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> ctx.reply("error.failed"));
                }
            });
        }).completes((s, args) -> args.length == 1 ? service.defs().stream().map(EventDef::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("stop").permission("nexusevents.admin").minArgs(1).executes(ctx ->
                plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                    boolean ok = service.stop(ctx.arg(0));
                    plugin.getServer().getScheduler().runTask(plugin, () -> ctx.reply(ok ? "admin.stopped" : "error.not-running"));
                })).completes((s, args) -> args.length == 1 ? service.defs().stream().map(EventDef::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("editor").permission("nexusevents.admin").playerOnly().executes(ctx -> new EditorListMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("reload").permission("nexusevents.admin").executes(ctx -> {
            plugin.reload();
            ctx.reply("info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    public static String minutes(long ms) {
        long m = Math.max(0, ms) / 60_000L;
        return m >= 60 ? (m / 60) + "h " + (m % 60) + "m" : m + "m";
    }
}
