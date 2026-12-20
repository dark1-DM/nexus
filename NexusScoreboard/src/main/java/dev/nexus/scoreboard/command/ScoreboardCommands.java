package dev.nexus.scoreboard.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.scoreboard.BoardService;
import dev.nexus.scoreboard.Layout;
import dev.nexus.scoreboard.NexusScoreboard;
import dev.nexus.scoreboard.menu.SettingsMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** {@code /scoreboard}. Name and aliases come from config.yml. */
public final class ScoreboardCommands {

    private ScoreboardCommands() {
    }

    public static void registerAll(NexusScoreboard plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "scoreboard", "sb",
                List.of("board", "nexusboard"), "nexusscoreboard.use", plugin.messages());
        if (cmd == null) {
            return;
        }
        BoardService boards = plugin.boards();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new SettingsMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });

        cmd.addSub(SubCommand.of("toggle").permission("nexusscoreboard.use").executes(ctx -> {
            String what = ctx.arg(0, "sidebar").toLowerCase(Locale.ROOT);
            if (!what.equals("sidebar") && !what.equals("tab")) {
                what = "sidebar";
            }
            Player target;
            if (ctx.size() >= 2) {
                if (!ctx.sender().hasPermission("nexusscoreboard.admin.others")) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                target = ctx.onlinePlayerArg(1).orElse(null);
                if (target == null) {
                    ctx.reply("error.unknown-player");
                    return;
                }
            } else if (ctx.isPlayer()) {
                target = ctx.player();
            } else {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            boolean on = toggle(boards, target, what.equals("tab"));
            boards.refresh(target);
            ctx.reply((what.equals("tab") ? "toggle.tab-" : "toggle.sidebar-") + (on ? "on" : "off"));
            if (target != ctx.sender()) {
                ctx.reply("toggle.other", Placeholders.of("player", target.getName()));
            }
        }).completes((s, a) -> a.length == 1 ? List.of("sidebar", "tab") : List.of()));

        cmd.addSub(SubCommand.of("layouts").permission("nexusscoreboard.admin.layouts").executes(ctx -> {
            ctx.reply("layouts.head");
            for (Layout l : boards.layouts().all()) {
                ctx.reply("layouts.entry", Placeholders.of("id", l.id(), "priority", l.priority(), "worlds",
                        l.worlds().isEmpty() ? "all" : String.join(",", l.worlds())).add("permission", l.permission().isEmpty() ? "none" : l.permission()));
            }
        }));

        cmd.addSub(SubCommand.of("which").permission("nexusscoreboard.admin.layouts").minArgs(1).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.unknown-player");
                return;
            }
            var r = boards.render(target);
            if (r == null) {
                ctx.reply("layouts.none", Placeholders.of("player", target.getName()));
            } else {
                ctx.reply("layouts.for", Placeholders.of("player", target.getName(), "id", r.layoutId()));
            }
        }));

        cmd.addSub(SubCommand.of("reload").permission("nexusscoreboard.admin.reload").executes(ctx -> {
            boolean ok = plugin.reload();
            if (ok) {
                ctx.reply("reloaded", Placeholders.of("layouts", boards.layouts().size()));
            } else {
                ctx.reply("reload-failed");
            }
        }));
        plugin.nexus().commands().register(cmd);
    }

    /** Flips one switch and returns whether it is now on. */
    public static boolean toggle(BoardService boards, Player player, boolean tab) {
        if (tab) {
            boolean on = !boards.prefs().tabOn(player.getUniqueId());
            boards.prefs().setTab(player.getUniqueId(), on);
            return on;
        }
        boolean on = !boards.prefs().sidebarOn(player.getUniqueId());
        boards.prefs().setSidebar(player.getUniqueId(), on);
        return on;
    }
}
