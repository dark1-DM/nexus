package dev.nexus.holograms.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.holograms.DecentImporter;
import dev.nexus.holograms.Hologram;
import dev.nexus.holograms.HologramService;
import dev.nexus.holograms.HologramService.Result;
import dev.nexus.holograms.Line;
import dev.nexus.holograms.NexusHolograms;
import dev.nexus.holograms.menu.HologramListMenu;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

/** {@code /holo}: every hologram command. The name and aliases come from config.yml. */
public final class HologramCommands {

    private HologramCommands() {
    }

    public static void registerAll(NexusHolograms plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "holo", "holo",
                List.of("hologram", "holograms"), "nexusholograms.admin", plugin.messages());
        if (cmd == null) {
            return;
        }
        HologramService svc = plugin.holograms();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new HologramListMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        BiFunction<CommandSender, String[], List<String>> names = (s, a) -> a.length == 1 ? holoNames(svc) : List.of();

        cmd.addSub(SubCommand.of("create").permission("nexusholograms.admin.create").playerOnly().minArgs(1).executes(ctx -> {
            String text = ctx.size() > 1 ? ctx.joined(1) : null;
            report(plugin, ctx, svc.create(ctx.arg(0), ctx.player().getLocation(), text), ctx.arg(0), "created");
        }));
        cmd.addSub(SubCommand.of("delete").aliases("remove").permission("nexusholograms.admin.delete").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.delete(ctx.arg(0)), ctx.arg(0), "deleted")).completes(names));
        cmd.addSub(SubCommand.of("list").permission("nexusholograms.admin").executes(ctx -> {
            if (ctx.isPlayer()) {
                new HologramListMenu(plugin).open(ctx.player());
                return;
            }
            for (Hologram h : svc.all()) {
                ctx.reply("list.entry", info(h));
            }
        }));
        cmd.addSub(SubCommand.of("edit").permission("nexusholograms.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            Hologram h = svc.get(ctx.arg(0));
            if (h == null) {
                unknown(plugin, ctx);
                return;
            }
            new dev.nexus.holograms.menu.HologramEditorMenu(plugin, h.name()).open(ctx.player());
        }).completes(names));
        cmd.addSub(SubCommand.of("addline").permission("nexusholograms.admin.edit").minArgs(2)
                .executes(ctx -> report(plugin, ctx, svc.addLine(ctx.arg(0), Line.text(ctx.joined(1))), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("additem").permission("nexusholograms.admin.edit").minArgs(2)
                .executes(ctx -> report(plugin, ctx, svc.addLine(ctx.arg(0), Line.item(ctx.arg(1))), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("setline").permission("nexusholograms.admin.edit").minArgs(3).executes(ctx -> {
            var n = ctx.intArg(1, 1, HologramService.MAX_LINES);
            if (n.isPresent()) {
                report(plugin, ctx, svc.setLine(ctx.arg(0), n.getAsInt() - 1, Line.text(ctx.joined(2))), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("insertline").permission("nexusholograms.admin.edit").minArgs(3).executes(ctx -> {
            var n = ctx.intArg(1, 1, HologramService.MAX_LINES);
            if (n.isPresent()) {
                report(plugin, ctx, svc.insertLine(ctx.arg(0), n.getAsInt() - 1, Line.text(ctx.joined(2))), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("removeline").permission("nexusholograms.admin.edit").minArgs(2).executes(ctx -> {
            var n = ctx.intArg(1, 1, HologramService.MAX_LINES);
            if (n.isPresent()) {
                report(plugin, ctx, svc.removeLine(ctx.arg(0), n.getAsInt() - 1), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("move").permission("nexusholograms.admin.edit").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.move(ctx.arg(0), ctx.player().getLocation()), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("teleport").aliases("tp").permission("nexusholograms.admin.teleport").playerOnly().minArgs(1).executes(ctx -> {
            Hologram h = svc.get(ctx.arg(0));
            if (h == null || !h.location().isWorldLoaded()) {
                unknown(plugin, ctx);
                return;
            }
            ctx.player().teleportAsync(h.location().toLocation());
        }).completes(names));
        cmd.addSub(SubCommand.of("near").permission("nexusholograms.admin").playerOnly().executes(ctx -> {
            double radius = ctx.size() > 0 ? ctx.doubleArg(0, 1, 500).orElse(20) : 20;
            for (Hologram h : svc.near(ctx.player().getLocation(), radius)) {
                ctx.reply("list.entry", info(h));
            }
        }));
        cmd.addSub(SubCommand.of("info").permission("nexusholograms.admin").minArgs(1).executes(ctx -> {
            Hologram h = svc.get(ctx.arg(0));
            if (h == null) {
                unknown(plugin, ctx);
                return;
            }
            ctx.reply("info.head", info(h));
            int i = 1;
            for (Line l : h.lines()) {
                ctx.reply("info.line", Placeholders.of("n", String.valueOf(i++)).add("type", l.type().name().toLowerCase(Locale.ROOT))
                        .add("content", dev.nexus.core.message.TextFormatter.escape(l.content())));
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("permission").permission("nexusholograms.admin.edit").minArgs(2).executes(ctx -> {
            String p = ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1);
            report(plugin, ctx, svc.setPermission(ctx.arg(0), p), ctx.arg(0), "edited");
        }).completes(names));
        cmd.addSub(SubCommand.of("interval").permission("nexusholograms.admin.edit").minArgs(2).executes(ctx -> {
            var n = ctx.intArg(1, 0, 72_000);
            if (n.isPresent()) {
                report(plugin, ctx, svc.setInterval(ctx.arg(0), n.getAsInt()), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("personal").permission("nexusholograms.admin.edit").minArgs(2)
                .executes(ctx -> report(plugin, ctx, svc.setPersonal(ctx.arg(0), flag(ctx.arg(1))), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("enable").permission("nexusholograms.admin.edit").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.setEnabled(ctx.arg(0), true), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("disable").permission("nexusholograms.admin.edit").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.setEnabled(ctx.arg(0), false), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("scale").permission("nexusholograms.admin.edit").minArgs(2).executes(ctx -> {
            var d = ctx.doubleArg(1, 0.2, 8);
            if (d.isPresent()) {
                report(plugin, ctx, svc.setScale(ctx.arg(0), (float) d.getAsDouble()), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("hide").permission("nexusholograms.admin.edit").minArgs(2).executes(ctx -> hide(plugin, ctx, true))
                .completes((s, a) -> a.length == 1 ? holoNames(svc) : a.length == 2 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("show").permission("nexusholograms.admin.edit").minArgs(2).executes(ctx -> hide(plugin, ctx, false))
                .completes((s, a) -> a.length == 1 ? holoNames(svc) : a.length == 2 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("import").permission("nexusholograms.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("decentholograms")) {
                ctx.reply("import.usage");
                return;
            }
            File folder = new File(plugin.getDataFolder().getParentFile(), "DecentHolograms");
            if (!new File(folder, "holograms").isDirectory()) {
                ctx.reply("import.none");
                return;
            }
            DecentImporter.Outcome out = DecentImporter.run(folder, svc);
            plugin.nexus().audit().record(ctx.sender(), plugin, "holograms-import", "decentholograms", String.valueOf(out.imported()));
            ctx.reply("import.done", Placeholders.of("count", String.valueOf(out.imported()))
                    .add("skipped", out.skipped().isEmpty() ? "-" : String.join(", ", out.skipped())));
        }).completes((s, a) -> a.length == 1 ? List.of("decentholograms") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusholograms.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static boolean flag(String s) {
        return s.equalsIgnoreCase("true") || s.equalsIgnoreCase("on") || s.equalsIgnoreCase("yes");
    }

    private static void hide(NexusHolograms plugin, CommandContext ctx, boolean hidden) {
        OfflinePlayer p = plugin.getServer().getOfflinePlayerIfCached(ctx.arg(1));
        if (p == null) {
            plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(1)));
            return;
        }
        report(plugin, ctx, plugin.holograms().hideFor(ctx.arg(0), p.getUniqueId(), hidden), ctx.arg(0), "edited");
    }

    public static Placeholders info(Hologram h) {
        return Placeholders.of("name", h.name()).add("world", h.location().world()).add("coordinates", h.location().coordinates())
                .add("lines", String.valueOf(h.lines().size())).add("interval", String.valueOf(h.updateTicks()))
                .add("permission", h.permission().isEmpty() ? "-" : h.permission())
                .add("personal", String.valueOf(h.personal())).add("enabled", String.valueOf(h.enabled()));
    }

    private static void unknown(NexusHolograms plugin, CommandContext ctx) {
        ctx.reply("error.unknown", Placeholders.of("name", ctx.arg(0)));
    }

    private static void report(NexusHolograms plugin, CommandContext ctx, Result r, String name, String ok) {
        Placeholders ph = Placeholders.of("name", name);
        switch (r) {
            case OK -> {
                plugin.nexus().audit().record(ctx.sender(), plugin, "holograms-" + ok, name, "");
                ctx.reply("done." + ok, ph);
            }
            case EXISTS -> ctx.reply("error.exists", ph);
            case UNKNOWN -> ctx.reply("error.unknown", ph);
            case BAD_NAME -> ctx.reply("error.bad-name", ph);
            case BAD_LINE -> ctx.reply("error.bad-line", ph);
            case TOO_MANY -> ctx.reply("error.too-many", ph);
            case BAD_VALUE -> ctx.reply("error.bad-value", ph);
            case WORLD_MISSING -> ctx.reply("error.world", ph);
        }
    }

    private static List<String> holoNames(HologramService svc) {
        return svc.all().stream().map(Hologram::name).toList();
    }

    private static List<String> online(NexusHolograms plugin) {
        return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
