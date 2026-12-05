package dev.nexus.spawn.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.spawn.NexusSpawn;
import dev.nexus.spawn.Spawn;
import dev.nexus.spawn.menu.SpawnsMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/** /spawn, /setspawn, /delspawn and /spawns. Names and aliases come from config.yml. */
public final class SpawnCommands {

    private SpawnCommands() {
    }

    public static void registerAll(NexusSpawn plugin) {
        plugin.nexus().commands().register(spawn(plugin));
        plugin.nexus().commands().register(setSpawn(plugin));
        plugin.nexus().commands().register(delSpawn(plugin));
        plugin.nexus().commands().register(spawns(plugin));
    }

    static NexusCommand spawn(NexusSpawn plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "spawn", "spawn",
                List.of("hub", "lobby"), "nexusspawn.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                return;
            }
            plugin.spawns().teleport(ctx.player(), null, true);
        });
        cmd.addSub(SubCommand.of("send").permission("nexusspawn.admin.send").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            Spawn spawn = null;
            if (ctx.size() >= 2) {
                spawn = plugin.spawns().get(ctx.arg(1));
                if (spawn == null) {
                    plugin.messages().send(ctx.sender(), "spawn.unknown", Placeholders.of("spawn", ctx.arg(1)));
                    return;
                }
            }
            plugin.spawns().teleport(target, spawn, false);
            plugin.nexus().audit().record(ctx.sender(), plugin, "spawn-send", target.getName(), spawn == null ? "" : spawn.name());
            plugin.messages().send(ctx.sender(), "admin.sent", Placeholders.of("player", target.getName()));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : args.length == 2 ? names(plugin) : List.of()));
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            if (ctx.isPlayer()) {
                new SpawnsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                list(plugin, ctx.sender());
            }
        }));
        cmd.fallback(ctx -> {
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            Spawn spawn = plugin.spawns().get(ctx.arg(0));
            if (spawn == null || !plugin.spawns().canUse(ctx.player(), spawn)
                    || spawn.name().equals(plugin.spawns().firstJoinName()) && !plugin.nexus().permissions().has(ctx.player(), "nexusspawn.admin.set")) {
                plugin.messages().send(ctx.sender(), "spawn.unknown", Placeholders.of("spawn", ctx.arg(0)));
                return;
            }
            plugin.spawns().teleport(ctx.player(), spawn, true);
        }, (sender, args) -> args.length == 1 && sender instanceof Player p
                ? plugin.spawns().all().stream().filter(s -> plugin.spawns().canUse(p, s)
                        && !s.name().equals(plugin.spawns().firstJoinName())).map(Spawn::name).toList()
                : List.of());
        return cmd;
    }

    static NexusCommand setSpawn(NexusSpawn plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "setspawn", "setspawn",
                List.of(), "nexusspawn.admin.set", plugin.messages());
        if (cmd == null) {
            return null;
        }
        java.util.function.Consumer<dev.nexus.core.command.CommandContext> set = ctx -> {
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            String name = ctx.size() >= 1 ? ctx.arg(0) : plugin.spawns().mainName();
            int priority = Integer.MIN_VALUE;
            if (ctx.size() >= 2) {
                var p = ctx.intArg(1, -1000, 1000);
                if (p.isEmpty()) {
                    return;
                }
                priority = p.getAsInt();
            }
            String permission = ctx.size() >= 3 ? (ctx.arg(2).equals("-") ? "" : ctx.arg(2)) : null;
            if (!plugin.spawns().set(name, ctx.player().getLocation(), permission, priority)) {
                plugin.messages().send(ctx.sender(), "admin.bad-name", Placeholders.of("spawn", name));
                return;
            }
            plugin.messages().send(ctx.sender(), "admin.set", plugin.spawns().placeholders(plugin.spawns().get(name)));
        };
        cmd.defaultAction(set);
        cmd.fallback(set, (sender, args) -> switch (args.length) {
            case 1 -> {
                List<String> n = new java.util.ArrayList<>(names(plugin));
                n.add(plugin.spawns().mainName());
                n.add(plugin.spawns().firstJoinName());
                yield n.stream().distinct().toList();
            }
            case 2 -> List.of("0", "10", "100");
            case 3 -> List.of("-", "nexusspawn.spawn.vip");
            default -> List.of();
        });
        return cmd;
    }

    static NexusCommand delSpawn(NexusSpawn plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "delspawn", "delspawn",
                List.of("removespawn"), "nexusspawn.admin.set", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "admin.delspawn-usage"));
        cmd.fallback(ctx -> {
            if (!plugin.spawns().delete(ctx.arg(0))) {
                plugin.messages().send(ctx.sender(), "spawn.unknown", Placeholders.of("spawn", ctx.arg(0)));
                return;
            }
            plugin.messages().send(ctx.sender(), "admin.deleted", Placeholders.of("spawn", ctx.arg(0)));
        }, (sender, args) -> args.length == 1 ? names(plugin) : List.of());
        return cmd;
    }

    static NexusCommand spawns(NexusSpawn plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "spawns", "spawns",
                List.of(), "nexusspawn.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new SpawnsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                list(plugin, ctx.sender());
            }
        });
        cmd.addSub(SubCommand.of("worlds").permission("nexusspawn.admin.set").executes(ctx -> {
            var links = plugin.spawns().worldSpawnNames();
            plugin.messages().send(ctx.sender(), "worlds.header", Placeholders.of("count", links.size()));
            links.forEach((world, spawn) -> plugin.messages().send(ctx.sender(), "worlds.entry",
                    Placeholders.of("world", world, "spawn", spawn,
                            "status", plugin.messages().file().getString(plugin.spawns().get(spawn) == null
                                    ? "worlds.missing" : "worlds.ok", ""))));
        }));
        cmd.addSub(SubCommand.of("world").aliases("setworld").permission("nexusspawn.admin.set").minArgs(2).executes(ctx -> {
            String world = ctx.arg(0);
            if (plugin.getServer().getWorld(world) == null) {
                plugin.messages().send(ctx.sender(), "worlds.unknown-world", Placeholders.of("world", world));
                return;
            }
            if (ctx.arg(1).equalsIgnoreCase("none") || ctx.arg(1).equals("-")) {
                plugin.spawns().setWorldSpawn(world, null);
                plugin.nexus().audit().record(ctx.sender(), plugin, "spawn-world", world, "none");
                plugin.spawns().load();
                plugin.messages().send(ctx.sender(), "worlds.removed", Placeholders.of("world", world));
                return;
            }
            Spawn spawn = plugin.spawns().get(ctx.arg(1));
            if (spawn == null) {
                plugin.messages().send(ctx.sender(), "spawn.unknown", Placeholders.of("spawn", ctx.arg(1)));
                return;
            }
            plugin.spawns().setWorldSpawn(world, spawn.name());
            plugin.nexus().audit().record(ctx.sender(), plugin, "spawn-world", world, spawn.name());
            plugin.spawns().load();
            plugin.messages().send(ctx.sender(), "worlds.set", Placeholders.of("world", world, "spawn", spawn.name()));
        }).completes((sender, args) -> args.length == 1
                ? plugin.getServer().getWorlds().stream().map(org.bukkit.World::getName).toList()
                : args.length == 2 ? java.util.stream.Stream.concat(names(plugin).stream(), java.util.stream.Stream.of("none")).toList()
                : List.of()));
        cmd.addSub(SubCommand.of("onboarding").aliases("tutorial").permission("nexusspawn.admin.onboarding").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            boolean stop = ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("stop");
            plugin.nexus().audit().record(ctx.sender(), plugin, "spawn-onboarding", target.getName(), stop ? "stop" : "start");
            if (stop) {
                plugin.onboarding().stop(target.getUniqueId());
                plugin.messages().send(ctx.sender(), "onboarding-admin.stopped", Placeholders.of("player", target.getName()));
            } else if (plugin.onboarding().start(target)) {
                plugin.messages().send(ctx.sender(), "onboarding-admin.started", Placeholders.of("player", target.getName()));
            } else {
                plugin.messages().send(ctx.sender(), "onboarding-admin.no-steps");
            }
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : args.length == 2 ? List.of("stop") : List.of()));
        cmd.addSub(SubCommand.of("import").permission("nexusspawn.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("essentials")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("import").orElseThrow());
                return;
            }
            new dev.nexus.spawn.importer.EssentialsSpawnImporter(plugin)
                    .start(ctx.sender(), ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("overwrite"));
        }).completes((sender, args) -> args.length == 1 ? List.of("essentials") : args.length == 2 ? List.of("overwrite") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusspawn.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.spawns().all().size()));
        }));
        return cmd;
    }

    static void list(NexusSpawn plugin, CommandSender to) {
        plugin.messages().send(to, "list.header", Placeholders.of("count", plugin.spawns().all().size()));
        for (Spawn s : plugin.spawns().all()) {
            plugin.messages().send(to, "list.entry", plugin.spawns().placeholders(s));
        }
    }

    private static List<String> names(NexusSpawn plugin) {
        return plugin.spawns().all().stream().map(Spawn::name).toList();
    }

    private static List<String> online(NexusSpawn plugin) {
        return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
