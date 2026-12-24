package dev.nexus.worlds.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.worlds.CreateArgs;
import dev.nexus.worlds.ManagedWorld;
import dev.nexus.worlds.NexusWorlds;
import dev.nexus.worlds.PendingConfirms;
import dev.nexus.worlds.Result;
import dev.nexus.worlds.WorldManager;
import dev.nexus.worlds.menu.WorldsMenu;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Registers /worlds. */
public final class WorldsCommands {

    private WorldsCommands() {
    }

    public static void registerAll(NexusWorlds plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    public static NexusCommand build(NexusWorlds plugin) {
        MessageBundle msg = plugin.messages();
        WorldManager mgr = plugin.manager();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "worlds", "worlds", List.of("nworlds", "nxw"),
                "nexusworlds.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new WorldsMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            var views = mgr.views();
            msg.send(ctx.sender(), "info.list-header", Placeholders.of("count", views.size(), "managed", mgr.managedWorlds().size(),
                    "max", mgr.settings().maxWorlds()));
            for (var v : views) {
                msg.send(ctx.sender(), v.managed() ? "info.line-managed" : "info.line-server", Placeholders.create().add("world", v.name())
                        .add("state", state(v)).add("environment", env(v.environment())).add("players", v.players()));
            }
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            var found = mgr.view(ctx.arg(0));
            if (found.isEmpty()) {
                msg.send(ctx.sender(), "error.unknown-world", Placeholders.of("world", ctx.arg(0)));
                return;
            }
            var v = found.get();
            Placeholders ph = Placeholders.create().add("world", v.name()).add("state", state(v)).add("environment", env(v.environment()))
                    .add("players", v.players());
            if (v.managed()) {
                ManagedWorld m = v.record();
                msg.send(ctx.sender(), "info.detail-managed", ph.add("kind", m.spec().kind().name().toLowerCase(Locale.ROOT))
                        .add("seed", m.spec().seed() == null ? "-" : String.valueOf(m.spec().seed()))
                        .add("difficulty", m.spec().difficulty().name().toLowerCase(Locale.ROOT)).add("pvp", onOff(m.pvp()))
                        .add("autoload", onOff(m.autoload())).add("created", java.time.Instant.ofEpochMilli(m.createdAt()).toString().substring(0, 10))
                        .add("backups", mgr.backups(m.name()).size()));
            } else {
                msg.send(ctx.sender(), "info.detail-server", ph);
            }
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : List.of()));
        cmd.addSub(SubCommand.of("tp").aliases("teleport", "go").permission("nexusworlds.teleport").minArgs(1).executes(ctx -> {
            Player target = ctx.isPlayer() ? ctx.player() : null;
            if (ctx.size() > 1) {
                if (!ctx.sender().hasPermission("nexusworlds.teleport.others")) {
                    msg.send(ctx.sender(), "error.no-permission");
                    return;
                }
                target = Bukkit.getPlayerExact(ctx.arg(1));
                if (target == null) {
                    msg.send(ctx.sender(), "error.unknown-player", Placeholders.of("player", ctx.arg(1)));
                    return;
                }
            }
            if (target == null) {
                msg.send(ctx.sender(), "error.need-player");
                return;
            }
            String world = mgr.view(ctx.arg(0)).map(WorldManager.View::name).orElse(ctx.arg(0));
            if (!mgr.isLoaded(world)) {
                msg.send(ctx.sender(), "error.not-loaded", Placeholders.of("world", world));
                return;
            }
            Player who = target;
            mgr.teleport(who, world).thenAccept(r -> {
                if (r == TeleportResult.SUCCESS) {
                    msg.send(who, "info.teleported", Placeholders.of("world", world));
                } else if (r == TeleportResult.UNSAFE || r == TeleportResult.FAILED) {
                    msg.send(ctx.sender(), "error.teleport-failed", Placeholders.of("world", world));
                }
            });
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, true) : a.length == 2 ? onlineNames() : List.of()));
        cmd.addSub(SubCommand.of("create").permission("nexusworlds.create").minArgs(1).executes(ctx -> {
            var s = mgr.settings();
            var parsed = CreateArgs.parse(Arrays.asList(ctx.args()), s.defaultDifficulty(), s.defaultStructures());
            if (!parsed.ok()) {
                msg.send(ctx.sender(), "error." + parsed.error(), Placeholders.of("detail", parsed.detail()));
                return;
            }
            msg.send(ctx.sender(), "info.working");
            Result r = mgr.create(parsed.spec(), actor(ctx.sender()));
            plugin.report(ctx.sender(), r.ok() ? Result.ok("created", parsed.spec().name()) : r);
            if (r.ok()) {
                plugin.nexus().audit().record(ctx.sender(), plugin, "worlds.create", parsed.spec().name(), parsed.spec().kind() + "/" + parsed.spec().environment());
            }
        }).completes((s, a) -> a.length > 1 ? List.of("type=", "env=", "seed=", "difficulty=", "structures=") : List.of()));
        cmd.addSub(SubCommand.of("load").permission("nexusworlds.manage").minArgs(1).executes(ctx -> {
            msg.send(ctx.sender(), "info.working");
            plugin.report(ctx.sender(), mgr.load(ctx.arg(0)));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : List.of()));
        cmd.addSub(SubCommand.of("unload").permission("nexusworlds.manage").minArgs(1).executes(ctx -> {
            mgr.unload(ctx.arg(0)).thenAccept(r -> plugin.report(ctx.sender(), r));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, true) : List.of()));
        cmd.addSub(SubCommand.of("setspawn").permission("nexusworlds.manage").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            String world = p.getWorld().getName();
            plugin.report(p, mgr.setSpawn(world, p.getLocation()));
        }));
        cmd.addSub(SubCommand.of("difficulty").permission("nexusworlds.manage").minArgs(2).executes(ctx -> {
            Difficulty d = CreateArgs.difficulty(ctx.arg(1));
            if (d == null) {
                msg.send(ctx.sender(), "error.bad-difficulty", Placeholders.of("detail", ctx.arg(1)));
                return;
            }
            plugin.report(ctx.sender(), mgr.setDifficulty(ctx.arg(0), d));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : a.length == 2 ? List.of("peaceful", "easy", "normal", "hard") : List.of()));
        cmd.addSub(SubCommand.of("pvp").permission("nexusworlds.manage").minArgs(2).executes(ctx -> {
            String v = ctx.arg(1).toLowerCase(Locale.ROOT);
            if (!v.equals("on") && !v.equals("off")) {
                msg.send(ctx.sender(), "error.bad-option", Placeholders.of("detail", ctx.arg(1)));
                return;
            }
            plugin.report(ctx.sender(), mgr.setPvp(ctx.arg(0), v.equals("on")));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : a.length == 2 ? List.of("on", "off") : List.of()));
        cmd.addSub(SubCommand.of("autoload").permission("nexusworlds.manage").minArgs(2).executes(ctx -> {
            String v = ctx.arg(1).toLowerCase(Locale.ROOT);
            if (!v.equals("on") && !v.equals("off")) {
                msg.send(ctx.sender(), "error.bad-option", Placeholders.of("detail", ctx.arg(1)));
                return;
            }
            plugin.report(ctx.sender(), mgr.setAutoload(ctx.arg(0), v.equals("on")));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : a.length == 2 ? List.of("on", "off") : List.of()));
        cmd.addSub(SubCommand.of("regenerate").aliases("regen").permission("nexusworlds.regenerate").minArgs(1).executes(ctx -> {
            String world = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (mgr.managed(world).isEmpty()) {
                msg.send(ctx.sender(), "error.not-managed", Placeholders.of("world", world));
                return;
            }
            Long seed = ctx.size() > 1 ? CreateArgs.parseSeed(ctx.arg(1)) : null;
            plugin.confirms().arm(actor(ctx.sender()), PendingConfirms.Action.REGENERATE, world, seed, mgr.settings().confirmSeconds());
            msg.send(ctx.sender(), "info.armed-regenerate", Placeholders.of("world", world, "seconds", mgr.settings().confirmSeconds(),
                    "label", ctx.label()));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : List.of()));
        cmd.addSub(SubCommand.of("delete").permission("nexusworlds.delete").minArgs(1).executes(ctx -> {
            String world = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (mgr.managed(world).isEmpty()) {
                msg.send(ctx.sender(), "error.not-managed", Placeholders.of("world", world));
                return;
            }
            plugin.confirms().arm(actor(ctx.sender()), PendingConfirms.Action.DELETE, world, null, mgr.settings().confirmSeconds());
            msg.send(ctx.sender(), "info.armed-delete", Placeholders.of("world", world, "seconds", mgr.settings().confirmSeconds(), "label", ctx.label()));
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : List.of()));
        cmd.addSub(SubCommand.of("confirm").minArgs(1).executes(ctx -> {
            String world = ctx.arg(0).toLowerCase(Locale.ROOT);
            var pending = plugin.confirms().take(actor(ctx.sender()), world);
            if (pending.isEmpty()) {
                msg.send(ctx.sender(), "error.nothing-armed", Placeholders.of("world", world));
                return;
            }
            runConfirmed(plugin, ctx.sender(), pending.get());
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : List.of()));
        cmd.addSub(SubCommand.of("backups").permission("nexusworlds.manage").minArgs(1).executes(ctx -> {
            List<Path> files = mgr.backups(ctx.arg(0).toLowerCase(Locale.ROOT));
            if (files.isEmpty()) {
                msg.send(ctx.sender(), "info.no-backups", Placeholders.of("world", ctx.arg(0)));
                return;
            }
            msg.send(ctx.sender(), "info.backups-header", Placeholders.of("world", ctx.arg(0), "folder", mgr.backupDir().toString()));
            for (Path f : files) {
                long mb = f.toFile().length() / (1024 * 1024);
                msg.send(ctx.sender(), "info.backup-line", Placeholders.of("file", f.getFileName().toString(), "size", mb));
            }
        }).completes((s, a) -> a.length == 1 ? worldNames(mgr, false) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusworlds.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        return cmd;
    }

    /** Runs an armed delete or regenerate after its permission was checked once more, and writes the audit entry. */
    public static void runConfirmed(NexusWorlds plugin, CommandSender who, PendingConfirms.Pending p) {
        WorldManager mgr = plugin.manager();
        String perm = p.action() == PendingConfirms.Action.DELETE ? "nexusworlds.delete" : "nexusworlds.regenerate";
        if (!who.hasPermission(perm)) {
            plugin.messages().send(who, "error.no-permission");
            return;
        }
        plugin.messages().send(who, "info.working-backup", Placeholders.of("world", p.world()));
        var future = p.action() == PendingConfirms.Action.DELETE ? mgr.delete(p.world()) : mgr.regenerate(p.world(), p.seed());
        future.thenAccept(r -> {
            plugin.report(who, r);
            if (r.ok()) {
                plugin.nexus().audit().record(who, plugin, p.action() == PendingConfirms.Action.DELETE ? "worlds.delete" : "worlds.regenerate", p.world(),
                        "backup " + r.detail());
            }
        });
    }

    public static String actor(CommandSender s) {
        return s instanceof Player p ? p.getUniqueId().toString() : "console";
    }

    private static String state(WorldManager.View v) {
        return v.loaded() ? "loaded" : "unloaded";
    }

    private static String env(org.bukkit.World.Environment e) {
        return switch (e) {
            case NORMAL -> "overworld";
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> e.name().toLowerCase(Locale.ROOT);
        };
    }

    public static String onOff(boolean b) {
        return b ? "on" : "off";
    }

    private static List<String> worldNames(WorldManager mgr, boolean loadedOnly) {
        List<String> out = new ArrayList<>();
        for (var v : mgr.views()) {
            if (!loadedOnly || v.loaded()) {
                out.add(v.name());
            }
        }
        return out;
    }

    private static List<String> onlineNames() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
