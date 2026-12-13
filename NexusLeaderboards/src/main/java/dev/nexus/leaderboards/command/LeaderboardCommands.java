package dev.nexus.leaderboards.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.leaderboards.Entry;
import dev.nexus.leaderboards.Metric;
import dev.nexus.leaderboards.NexusLeaderboards;
import dev.nexus.leaderboards.Stats;
import dev.nexus.leaderboards.menu.BoardMenu;
import dev.nexus.leaderboards.menu.BoardsMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** {@code /lb}: rankings for players, refresh, reset and hologram boards for staff. */
public final class LeaderboardCommands {

    private LeaderboardCommands() {
    }

    public static void registerAll(NexusLeaderboards plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "leaderboard", "lb",
                List.of("leaderboards", "top", "baltop"), "nexusleaderboards.use", plugin.messages());
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new BoardsMenu(plugin).open(ctx.player());
            } else {
                list(plugin, ctx.sender());
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> list(plugin, ctx.sender())));
        cmd.addSub(SubCommand.of("stats").executes(ctx -> {
            Player target = ctx.size() > 0 ? plugin.getServer().getPlayerExact(ctx.arg(0)) : ctx.isPlayer() ? ctx.player() : null;
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0, "")));
                return;
            }
            Stats s = plugin.boards().stats().stats(target.getUniqueId());
            ctx.reply("stats", Placeholders.of("player", target.getName()).add("kills", s.kills()).add("deaths", s.deaths())
                    .add("kdr", String.format(Locale.ROOT, "%.2f", s.kdr())).add("streak", s.streak()).add("best", s.bestStreak()));
        }).completes((s, a) -> a.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("refresh").permission("nexusleaderboards.admin.refresh").executes(ctx -> {
            if (ctx.size() > 0) {
                Metric m = plugin.boards().registry().get(ctx.arg(0));
                if (m == null) {
                    ctx.reply("unknown", Placeholders.of("metric", ctx.arg(0)));
                    return;
                }
                plugin.boards().refresh(m);
            } else {
                plugin.boards().refreshAll();
            }
            ctx.reply("refreshing");
        }).completes((s, a) -> a.length == 1 ? plugin.boards().registry().ids() : List.of()));
        cmd.addSub(SubCommand.of("reset").permission("nexusleaderboards.admin.reset").minArgs(1).executes(ctx -> {
            if (ctx.arg(0).equalsIgnoreCase("all")) {
                if (ctx.size() < 2 || !ctx.arg(1).equalsIgnoreCase("confirm")) {
                    ctx.reply("reset.confirm");
                    return;
                }
                plugin.store().resetAll().thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                    plugin.getServer().getOnlinePlayers().forEach(p -> plugin.boards().stats().reload(p.getUniqueId(), p.getName()));
                    plugin.boards().refreshAll();
                }));
                plugin.nexus().audit().record(ctx.sender(), plugin, "leaderboards-reset", "all", "");
                ctx.reply("reset.all");
                return;
            }
            var target = plugin.getServer().getOfflinePlayerIfCached(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            plugin.store().reset(target.getUniqueId()).thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                Player online = target.getPlayer();
                if (online != null) {
                    plugin.boards().stats().reload(online.getUniqueId(), online.getName());
                }
            }));
            plugin.nexus().audit().record(ctx.sender(), plugin, "leaderboards-reset", target.getName() == null ? ctx.arg(0) : target.getName(), "");
            ctx.reply("reset.player", Placeholders.of("player", ctx.arg(0)));
        }).completes((s, a) -> a.length == 1 ? List.of("all") : a.length == 2 ? List.of("confirm") : List.of()));
        cmd.addSub(SubCommand.of("hologram").permission("nexusleaderboards.admin.hologram").playerOnly().minArgs(1).executes(ctx -> {
            Metric m = plugin.boards().registry().get(ctx.arg(0));
            if (m == null) {
                ctx.reply("unknown", Placeholders.of("metric", ctx.arg(0)));
                return;
            }
            if (!plugin.getServer().getPluginManager().isPluginEnabled("NexusHolograms")) {
                ctx.reply("hologram.missing");
                return;
            }
            String name = ctx.size() > 1 ? ctx.arg(1) : "lb-" + m.id();
            boolean result = dev.nexus.leaderboards.HologramBoards.create(plugin, m, name, ctx.player().getLocation());
            ctx.reply(result ? "hologram.created" : "hologram.failed", Placeholders.of("name", name));
        }).completes((s, a) -> a.length == 1 ? plugin.boards().registry().ids() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusleaderboards.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        cmd.fallback(ctx -> {
            Metric m = plugin.boards().registry().get(ctx.arg(0));
            if (m == null || !plugin.boards().enabled(m)) {
                ctx.reply("unknown", Placeholders.of("metric", ctx.arg(0)));
                return;
            }
            if (ctx.isPlayer()) {
                new BoardMenu(plugin, m).open(ctx.player());
            } else {
                print(plugin, ctx.sender(), m);
            }
        }, (sender, args) -> args.length == 1 ? plugin.boards().registry().ids() : List.of());
        plugin.nexus().commands().register(cmd);
    }

    private static void list(NexusLeaderboards plugin, CommandSender sender) {
        for (Metric m : plugin.boards().registry().all()) {
            if (plugin.boards().enabled(m)) {
                plugin.messages().send(sender, "list.entry", Placeholders.of("id", m.id()).add("name", plugin.boards().displayName(m)));
            }
        }
    }

    private static void print(NexusLeaderboards plugin, CommandSender sender, Metric m) {
        plugin.messages().send(sender, "top.head", Placeholders.of("name", plugin.boards().displayName(m)));
        int rank = 1;
        for (Entry e : plugin.boards().top(m.id())) {
            plugin.messages().send(sender, "top.entry", Placeholders.of("rank", rank++).add("player", e.name())
                    .add("value", plugin.boards().format(m, e.value())));
        }
    }

    private static List<String> online(NexusLeaderboards plugin) {
        return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
