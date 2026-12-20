package dev.nexus.portals.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.portals.Destination;
import dev.nexus.portals.NexusPortals;
import dev.nexus.portals.Portal;
import dev.nexus.portals.PortalListener;
import dev.nexus.portals.PortalService;
import dev.nexus.portals.PortalService.Result;
import dev.nexus.portals.menu.PortalEditorMenu;
import dev.nexus.portals.menu.PortalListMenu;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

/** {@code /portal}: everything about portals. Name and aliases come from config.yml. */
public final class PortalCommands {

    private PortalCommands() {
    }

    public static void registerAll(NexusPortals plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "portal", "portal",
                List.of("portals"), "nexusportals.admin", plugin.messages());
        if (cmd == null) {
            return;
        }
        PortalService svc = plugin.portals();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new PortalListMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        BiFunction<CommandSender, String[], List<String>> names = (s, a) -> a.length == 1 ? portalNames(svc) : List.of();

        cmd.addSub(SubCommand.of("wand").permission("nexusportals.admin.create").playerOnly().executes(ctx -> {
            ctx.player().getInventory().addItem(plugin.listener().createWand());
            ctx.reply("wand.given");
        }));
        cmd.addSub(SubCommand.of("create").permission("nexusportals.admin.create").playerOnly().minArgs(1).executes(ctx -> {
            int[] box;
            String world;
            if (ctx.size() >= 3 && ctx.arg(1).equalsIgnoreCase("region")) {
                world = ctx.player().getWorld().getName();
                box = plugin.regionBox(world, ctx.arg(2));
                if (box == null) {
                    ctx.reply("error.no-region", Placeholders.of("region", ctx.arg(2)));
                    return;
                }
            } else {
                PortalListener.Selection s = plugin.listener().selection(ctx.player().getUniqueId());
                if (!s.complete()) {
                    ctx.reply("error.no-selection");
                    return;
                }
                world = s.world;
                box = s.box();
            }
            report(plugin, ctx, svc.create(ctx.arg(0), world, box), ctx.arg(0), "created");
        }).completes((s, a) -> a.length == 2 ? List.of("region") : List.of()));
        cmd.addSub(SubCommand.of("redefine").permission("nexusportals.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            PortalListener.Selection s = plugin.listener().selection(ctx.player().getUniqueId());
            if (!s.complete()) {
                ctx.reply("error.no-selection");
                return;
            }
            report(plugin, ctx, svc.redefine(ctx.arg(0), s.world, s.box()), ctx.arg(0), "edited");
        }).completes(names));
        cmd.addSub(SubCommand.of("delete").aliases("remove").permission("nexusportals.admin.delete").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.delete(ctx.arg(0)), ctx.arg(0), "deleted")).completes(names));
        cmd.addSub(SubCommand.of("list").permission("nexusportals.admin").executes(ctx -> {
            if (ctx.isPlayer()) {
                new PortalListMenu(plugin).open(ctx.player());
                return;
            }
            for (Portal p : svc.all()) {
                ctx.reply("list.entry", info(p));
            }
        }));
        cmd.addSub(SubCommand.of("edit").permission("nexusportals.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            if (svc.get(ctx.arg(0)) == null) {
                ctx.reply("error.unknown", Placeholders.of("name", ctx.arg(0)));
                return;
            }
            new PortalEditorMenu(plugin, svc.get(ctx.arg(0)).name()).open(ctx.player());
        }).completes(names));
        cmd.addSub(SubCommand.of("info").permission("nexusportals.admin").minArgs(1).executes(ctx -> {
            Portal p = svc.get(ctx.arg(0));
            if (p == null) {
                ctx.reply("error.unknown", Placeholders.of("name", ctx.arg(0)));
                return;
            }
            ctx.reply("info.head", info(p));
            int i = 1;
            for (String line : p.commands()) {
                ctx.reply("info.command", Placeholders.of("n", i++).add("line", dev.nexus.core.message.TextFormatter.escape(line)));
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("tp").permission("nexusportals.admin.teleport").playerOnly().minArgs(1).executes(ctx -> {
            Portal p = svc.get(ctx.arg(0));
            World w = p == null ? null : plugin.getServer().getWorld(p.world());
            if (w == null) {
                ctx.reply("error.unknown", Placeholders.of("name", ctx.arg(0)));
                return;
            }
            StoredLocation c = svc.boxCenter(p);
            ctx.player().teleportAsync(c.toLocation());
        }).completes(names));
        cmd.addSub(SubCommand.of("setdest").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> {
            String type = ctx.arg(1).toLowerCase(Locale.ROOT);
            Destination d;
            switch (type) {
                case "here" -> {
                    if (!ctx.isPlayer()) {
                        plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                        return;
                    }
                    d = Destination.at(StoredLocation.of(ctx.player().getLocation()));
                }
                case "world" -> {
                    if (ctx.size() < 3 || plugin.getServer().getWorld(ctx.arg(2)) == null) {
                        ctx.reply("error.no-world", Placeholders.of("world", ctx.arg(2, "")));
                        return;
                    }
                    d = Destination.world(plugin.getServer().getWorld(ctx.arg(2)).getName());
                }
                case "spawn" -> {
                    if (ctx.size() < 3 || !plugin.spawnNames().contains(ctx.arg(2).toLowerCase(Locale.ROOT))) {
                        ctx.reply("error.no-spawn", Placeholders.of("spawn", ctx.arg(2, "")));
                        return;
                    }
                    d = Destination.spawn(ctx.arg(2).toLowerCase(Locale.ROOT));
                }
                case "none" -> d = Destination.NONE;
                default -> {
                    ctx.reply("error.bad-value", Placeholders.of("name", ctx.arg(0)));
                    return;
                }
            }
            report(plugin, ctx, svc.setDestination(ctx.arg(0), d), ctx.arg(0), "edited");
        }).completes((s, a) -> switch (a.length) {
            case 1 -> portalNames(svc);
            case 2 -> List.of("here", "world", "spawn", "none");
            case 3 -> a[1].equalsIgnoreCase("world") ? plugin.getServer().getWorlds().stream().map(World::getName).toList()
                    : a[1].equalsIgnoreCase("spawn") ? plugin.spawnNames() : List.of();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("permission").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.setPermission(ctx.arg(0), ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1)), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("cooldown").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> {
            var n = ctx.intArg(1, 0, 86_400);
            if (n.isPresent()) {
                report(plugin, ctx, svc.setCooldown(ctx.arg(0), n.getAsInt()), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("warmup").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> {
            var n = ctx.intArg(1, 0, 30);
            if (n.isPresent()) {
                report(plugin, ctx, svc.setWarmup(ctx.arg(0), n.getAsInt()), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("safe").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.setSafeCheck(ctx.arg(0), flag(ctx.arg(1))), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("enable").permission("nexusportals.admin.edit").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.setEnabled(ctx.arg(0), true), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("disable").permission("nexusportals.admin.edit").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.setEnabled(ctx.arg(0), false), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("particle").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.setParticle(ctx.arg(0), ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1)), ctx.arg(0), "edited"))
                .completes((s, a) -> a.length == 1 ? portalNames(svc) : a.length == 2
                        ? java.util.stream.Stream.concat(java.util.stream.Stream.of("none"), java.util.Arrays.stream(Particle.values())
                                .map(p -> p.name().toLowerCase(Locale.ROOT))).toList() : List.of()));
        cmd.addSub(SubCommand.of("sound").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.setSound(ctx.arg(0), ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1)), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("message").permission("nexusportals.admin.edit").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.setMessage(ctx.arg(0), ctx.joined(1).equalsIgnoreCase("none") ? "" : ctx.joined(1)), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("addcommand").permission("nexusportals.admin.commands").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.addCommand(ctx.arg(0), ctx.joined(1)), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("delcommand").permission("nexusportals.admin.commands").minArgs(2).executes(ctx -> {
            var n = ctx.intArg(1, 1, PortalService.MAX_COMMANDS);
            if (n.isPresent()) {
                report(plugin, ctx, svc.removeCommand(ctx.arg(0), n.getAsInt() - 1), ctx.arg(0), "edited");
            }
        }).completes(names));
        cmd.addSub(SubCommand.of("clearcommands").permission("nexusportals.admin.commands").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.clearCommands(ctx.arg(0)), ctx.arg(0), "edited")).completes(names));
        cmd.addSub(SubCommand.of("reload").permission("nexusportals.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static boolean flag(String s) {
        return s.equalsIgnoreCase("true") || s.equalsIgnoreCase("on") || s.equalsIgnoreCase("yes");
    }

    public static Placeholders info(Portal p) {
        return Placeholders.of("name", p.name()).add("world", p.world())
                .add("min", p.minX() + " " + p.minY() + " " + p.minZ()).add("max", p.maxX() + " " + p.maxY() + " " + p.maxZ())
                .add("destination", p.destination().describe()).add("permission", p.permission().isEmpty() ? "-" : p.permission())
                .add("cooldown", p.cooldownSeconds()).add("warmup", p.warmupSeconds()).add("safe", p.safeCheck()).add("enabled", p.enabled())
                .add("particle", p.particle().isEmpty() ? "-" : p.particle().toLowerCase(Locale.ROOT)).add("commands", p.commands().size());
    }

    private static void report(NexusPortals plugin, CommandContext ctx, Result r, String name, String ok) {
        Placeholders ph = Placeholders.of("name", name);
        switch (r) {
            case OK -> {
                plugin.nexus().audit().record(ctx.sender(), plugin, "portals-" + ok, name, "");
                ctx.reply("done." + ok, ph);
            }
            case EXISTS -> ctx.reply("error.exists", ph);
            case UNKNOWN -> ctx.reply("error.unknown", ph);
            case BAD_NAME -> ctx.reply("error.bad-name", ph);
            case BAD_VALUE -> ctx.reply("error.bad-value", ph);
            case TOO_MANY -> ctx.reply("error.too-many", ph);
            case TOO_BIG -> ctx.reply("error.too-big", ph.add("max", PortalService.MAX_VOLUME));
            case NO_SELECTION -> ctx.reply("error.no-selection", ph);
        }
    }

    private static List<String> portalNames(PortalService svc) {
        return svc.all().stream().map(Portal::name).toList();
    }
}
