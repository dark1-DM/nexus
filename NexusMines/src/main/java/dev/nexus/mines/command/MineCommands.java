package dev.nexus.mines.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mines.Mine;
import dev.nexus.mines.MineService;
import dev.nexus.mines.NexusMines;
import dev.nexus.mines.menu.MineListMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** /mine: list, info, tp, pos1, pos2, create, setexit, reset, delete, boost, tables, reload. */
public final class MineCommands {

    private MineCommands() {
    }

    public static void registerAll(NexusMines plugin) {
        MessageBundle msg = plugin.messages();
        MineService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "mine", "mine", List.of("mines"), "nexusmines.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new MineListMenu(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            if (s.mines().isEmpty()) {
                ctx.reply("list.none");
            }
            for (Mine m : s.mines().values()) {
                ctx.reply("list.line", Placeholders.create().add("id", m.id).add("percent", Math.round(m.minedFraction() * 100)).add("eta", s.eta(m)));
            }
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            Mine m = s.mines().get(ctx.arg(0).toLowerCase());
            if (m == null) {
                ctx.reply("no-such-mine");
                return;
            }
            ctx.reply("info", Placeholders.create().add("id", m.id).add("world", m.world).add("table", m.table).add("size", m.volume()).add("percent", Math.round(m.minedFraction() * 100))
                    .add("eta", s.eta(m)).add("percent-limit", m.resetPercent));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.mines().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("tp").playerOnly().minArgs(1).executes(ctx -> {
            Mine m = s.mines().get(ctx.arg(0).toLowerCase());
            if (m == null) {
                ctx.reply("no-such-mine");
                return;
            }
            if (m.resetting) {
                ctx.reply("tp.resetting");
                return;
            }
            var to = m.exit() != null ? m.exit() : m.center();
            plugin.nexus().teleports().teleport(ctx.player(), to, "mine");
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.mines().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("pos1").permission("nexusmines.admin.setup").playerOnly().executes(ctx -> {
            s.selection(ctx.player().getUniqueId())[0] = ctx.player().getLocation().getBlock().getLocation();
            ctx.reply("pos", Placeholders.of("n", 1));
        }));
        cmd.addSub(SubCommand.of("pos2").permission("nexusmines.admin.setup").playerOnly().executes(ctx -> {
            s.selection(ctx.player().getUniqueId())[1] = ctx.player().getLocation().getBlock().getLocation();
            ctx.reply("pos", Placeholders.of("n", 2));
        }));
        cmd.addSub(SubCommand.of("create").permission("nexusmines.admin.setup").playerOnly().minArgs(2).executes(ctx -> {
            int minutes = ctx.intArg(2, 0, 100000).orElse(s.settings().defaultResetMinutes());
            int percent = ctx.intArg(3, 0, 100).orElse(s.settings().defaultResetPercent());
            MineService.CreateResult r = s.create(ctx.player(), ctx.arg(0).toLowerCase(), ctx.arg(1).toLowerCase(), minutes, percent);
            ctx.reply("create." + r.name().toLowerCase(), Placeholders.of("id", ctx.arg(0)));
        }).completes((sender, a) -> a.length == 2 ? new ArrayList<>(s.tables().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("setexit").permission("nexusmines.admin.setup").playerOnly().minArgs(1).executes(ctx -> {
            Mine m = s.mines().get(ctx.arg(0).toLowerCase());
            if (m == null) {
                ctx.reply("no-such-mine");
                return;
            }
            Player p = ctx.player();
            m.hasExit = true;
            m.exitX = p.getLocation().getX();
            m.exitY = p.getLocation().getY();
            m.exitZ = p.getLocation().getZ();
            ctx.reply("setexit");
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.mines().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("reset").permission("nexusmines.admin.reset").minArgs(1).executes(ctx -> ctx.reply(s.reset(ctx.arg(0).toLowerCase()) ? "reset.started" : "reset.cannot",
                Placeholders.of("id", ctx.arg(0)))).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.mines().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("delete").permission("nexusmines.admin.delete").minArgs(1).executes(ctx -> ctx.reply(s.delete(ctx.arg(0).toLowerCase()) ? "deleted" : "no-such-mine"))
                .completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.mines().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("boost").permission("nexusmines.admin.reset").minArgs(2).executes(ctx -> {
            var mult = ctx.doubleArg(0, 1, 5);
            var minutes = ctx.intArg(1, 1, 1440);
            if (mult.isEmpty() || minutes.isEmpty()) {
                ctx.reply("boost.usage");
                return;
            }
            s.boost(mult.getAsDouble(), minutes.getAsInt());
            ctx.reply("boost.on", Placeholders.of("mult", mult.getAsDouble(), "minutes", minutes.getAsInt()));
        }));
        cmd.addSub(SubCommand.of("tables").permission("nexusmines.admin.setup").executes(ctx -> ctx.reply("tables", Placeholders.of("tables", String.join(", ", s.tables().keySet())))));
        cmd.addSub(SubCommand.of("reload").permission("nexusmines.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }
}
