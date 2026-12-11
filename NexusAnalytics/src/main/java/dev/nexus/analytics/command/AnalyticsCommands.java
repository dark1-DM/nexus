package dev.nexus.analytics.command;

import dev.nexus.analytics.Format;
import dev.nexus.analytics.NexusAnalytics;
import dev.nexus.analytics.Report;
import dev.nexus.analytics.menu.AnalyticsMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** /analytics: menu, report, player, export, forget, reload. */
public final class AnalyticsCommands {

    private AnalyticsCommands() {
    }

    public static void registerAll(NexusAnalytics plugin) {
        MessageBundle msg = plugin.messages();
        var service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "analytics", "analytics", List.of("stats"), "nexusanalytics.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new AnalyticsMenu(plugin, 7).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"report"});
            }
        });
        cmd.addSub(SubCommand.of("menu").playerOnly().executes(ctx -> new AnalyticsMenu(plugin, ctx.intArg(0, 1, 90).orElse(7)).open(ctx.player())));
        cmd.addSub(SubCommand.of("report").aliases("summary").executes(ctx -> {
            int days = ctx.intArg(0, 1, 90).orElse(7);
            service.report(days).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                msg.send(ctx.sender(), "report.header", Placeholders.of("days", r.days()));
                msg.send(ctx.sender(), "report.players", Placeholders.of("unique", r.uniquePlayers(), "new", r.newPlayers(), "peak", r.peakOnline()));
                msg.send(ctx.sender(), "report.sessions", Placeholders.of("sessions", r.sessions(), "avg", Format.duration(r.avgSessionMs()), "total", Format.duration(r.totalPlaytimeMs())));
                msg.send(ctx.sender(), "report.retention", Placeholders.of("d1", Format.percent(r.retentionDay1()), "d7", Format.percent(r.retentionDay7()), "tps", Format.tps(r.avgTps())));
                r.counters().entrySet().stream().limit(5).forEach(e -> msg.send(ctx.sender(), "report.counter", Placeholders.of("name", e.getKey(), "count", e.getValue())));
            }));
        }));
        cmd.addSub(SubCommand.of("player").minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> service.store().sessionsOf(uuid, 500).thenAccept(list ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> {
                            long total = list.stream().mapToLong(s -> Math.max(0, s.leftAt() - s.joinedAt())).sum();
                            long last = list.isEmpty() ? 0 : list.get(0).joinedAt();
                            msg.send(ctx.sender(), "player.summary", Placeholders.of("player", name, "sessions", list.size(), "total", Format.duration(total))
                                    .add("last", last == 0 ? "never" : new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date(last))));
                        }))))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("export").permission("nexusanalytics.export").executes(ctx -> {
            int days = ctx.intArg(0, 1, 366).orElse(30);
            service.report(days).thenAccept(r -> {
                Path dir = plugin.getDataFolder().toPath().resolve("exports");
                Path file = dir.resolve("analytics-" + java.time.LocalDate.now(service.settings().zone()) + "-" + days + "d.csv");
                try {
                    Files.createDirectories(dir);
                    Files.writeString(file, csv(r), StandardCharsets.UTF_8);
                    plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), "info.exported", Placeholders.of("file", plugin.getDataFolder().toPath().relativize(file).toString())));
                } catch (IOException e) {
                    plugin.getLogger().warning("Could not write " + file + ": " + e.getMessage());
                    plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), "error.export-failed"));
                }
            });
        }));
        cmd.addSub(SubCommand.of("forget").permission("nexusanalytics.admin.forget").minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> service.store().forget(uuid).thenAccept(n ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), "info.forgotten", Placeholders.of("player", name, "count", n))))))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusanalytics.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    static String csv(Report r) {
        StringBuilder sb = new StringBuilder("date,active_players,new_players,peak_online\n");
        for (Report.Day d : r.daily()) {
            sb.append(d.date()).append(',').append(d.active()).append(',').append(d.fresh()).append(',').append(d.peak()).append('\n');
        }
        sb.append('\n').append("counter,total\n");
        r.counters().forEach((k, v) -> sb.append(k.replace(",", "_")).append(',').append(v).append('\n'));
        return sb.toString();
    }
}
