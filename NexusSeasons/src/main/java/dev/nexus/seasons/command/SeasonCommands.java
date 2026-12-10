package dev.nexus.seasons.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.seasons.NexusSeasons;
import dev.nexus.seasons.Season;
import dev.nexus.seasons.SeasonService;
import dev.nexus.seasons.menu.SeasonMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

/** Registers /season. */
public final class SeasonCommands {

    private SeasonCommands() {
    }

    public static void registerAll(NexusSeasons plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    private static String worldOf(NexusSeasons plugin, CommandSender sender, String arg) {
        if (arg != null) {
            return arg;
        }
        if (sender instanceof Player p && plugin.service().enabledIn(p.getWorld().getName())) {
            return p.getWorld().getName();
        }
        List<String> worlds = plugin.service().settings().worlds();
        return worlds.isEmpty() ? plugin.getServer().getWorlds().getFirst().getName() : worlds.getFirst();
    }

    private static void info(NexusSeasons plugin, CommandSender sender, String world) {
        MessageBundle msg = plugin.messages();
        SeasonService s = plugin.service();
        var current = s.current(world);
        if (current.isEmpty()) {
            msg.send(sender, "error.not-enabled", Placeholders.of("world", world));
            return;
        }
        Season season = current.get();
        msg.send(sender, "info.current", Placeholders.create().parsed("season", season.display()).add("day", s.dayOfSeason(world))
                .add("length", s.settings().seasonLengthDays()).add("left", s.daysLeft(world)).add("world", world));
    }

    static NexusCommand build(NexusSeasons plugin) {
        MessageBundle msg = plugin.messages();
        SeasonService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "season", "season",
                List.of("seasons"), "nexusseasons.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new SeasonMenu(plugin, worldOf(plugin, ctx.sender(), null)).open(ctx.player());
            } else {
                info(plugin, ctx.sender(), worldOf(plugin, ctx.sender(), null));
            }
        });
        cmd.addSub(SubCommand.of("info").executes(ctx -> info(plugin, ctx.sender(), worldOf(plugin, ctx.sender(), ctx.size() > 0 ? ctx.arg(0) : null))));
        cmd.addSub(SubCommand.of("calendar").aliases("menu").playerOnly().executes(ctx ->
                new SeasonMenu(plugin, worldOf(plugin, ctx.sender(), null)).open(ctx.player())));
        cmd.addSub(SubCommand.of("set").permission("nexusseasons.admin.set").minArgs(1).executes(ctx -> {
            String world = worldOf(plugin, ctx.sender(), ctx.size() > 1 ? ctx.arg(1) : null);
            if (!service.enabledIn(world)) {
                msg.send(ctx.sender(), "error.not-enabled", Placeholders.of("world", world));
            } else if (service.set(world, ctx.arg(0).toLowerCase())) {
                plugin.nexus().audit().record(ctx.sender(), plugin, "season.set", world, ctx.arg(0));
                msg.send(ctx.sender(), "info.set", Placeholders.of("season", ctx.arg(0), "world", world));
            } else {
                msg.send(ctx.sender(), "error.unknown-season", Placeholders.of("season", ctx.arg(0)));
            }
        }).completes((sender, args) -> args.length == 1 ? service.settings().seasons().stream().map(Season::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("skip").permission("nexusseasons.admin.skip").executes(ctx -> {
            String world = worldOf(plugin, ctx.sender(), ctx.size() > 0 ? ctx.arg(0) : null);
            if (!service.enabledIn(world)) {
                msg.send(ctx.sender(), "error.not-enabled", Placeholders.of("world", world));
                return;
            }
            Season now = service.skip(world);
            plugin.nexus().audit().record(ctx.sender(), plugin, "season.skip", world, now.id());
            msg.send(ctx.sender(), "info.set", Placeholders.of("season", now.id(), "world", world));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusseasons.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        return cmd;
    }
}
