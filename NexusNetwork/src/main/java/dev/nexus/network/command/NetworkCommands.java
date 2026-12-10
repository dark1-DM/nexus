package dev.nexus.network.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.network.NetworkService;
import dev.nexus.network.NetworkStore;
import dev.nexus.network.NexusNetwork;
import dev.nexus.network.ServerInfo;
import dev.nexus.network.menu.ServersMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/** Registers /network. */
public final class NetworkCommands {

    private NetworkCommands() {
    }

    public static void registerAll(NexusNetwork plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    private static void async(NexusNetwork plugin, Runnable r) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, r);
    }

    private static void main(NexusNetwork plugin, Runnable r) {
        Bukkit.getScheduler().runTask(plugin, r);
    }

    static NexusCommand build(NexusNetwork plugin) {
        MessageBundle msg = plugin.messages();
        NetworkService net = plugin.network();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "network", "network", List.of("net", "servers"),
                "nexusnetwork.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new ServersMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            }
        });
        cmd.addSub(SubCommand.of("list").aliases("servers").executes(ctx -> async(plugin, () -> {
            List<ServerInfo> servers = net.servers();
            main(plugin, () -> {
                msg.send(ctx.sender(), "info.list-header", Placeholders.of("count", servers.size(), "me", net.serverId()));
                for (ServerInfo s : servers) {
                    msg.send(ctx.sender(), s.online() ? (s.maintenance() ? "info.server-maintenance" : "info.server-online") : "info.server-offline",
                            Placeholders.create().add("id", s.id()).add("group", s.group()).add("players", s.players()).add("max", s.maxPlayers())
                                    .add("tps", String.format(Locale.ROOT, "%.1f", s.tps())).add("version", s.version()));
                }
            });
        })));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> async(plugin, () -> {
            var s = net.server(ctx.arg(0));
            main(plugin, () -> {
                if (s.isEmpty()) {
                    msg.send(ctx.sender(), "error.unknown-server", Placeholders.of("server", ctx.arg(0)));
                    return;
                }
                ServerInfo i = s.get();
                msg.send(ctx.sender(), "info.detail", Placeholders.create().add("id", i.id()).add("group", i.group())
                        .add("tags", String.join(", ", i.tags())).add("address", i.host().isEmpty() ? "-" : i.host() + ":" + i.port())
                        .add("players", i.players()).add("max", i.maxPlayers()).add("version", i.version())
                        .add("state", i.online() ? (i.maintenance() ? "maintenance" : "online") : "offline"));
            });
        })).completes((s, a) -> a.length == 1 ? net.servers().stream().map(ServerInfo::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("find").permission("nexusnetwork.find").minArgs(1).executes(ctx -> async(plugin, () -> {
            var p = net.find(ctx.arg(0));
            main(plugin, () -> msg.send(ctx.sender(), p.isPresent() ? "info.found" : "error.not-found",
                    Placeholders.of("player", p.map(NetworkStore.Presence::name).orElse(ctx.arg(0)), "server", p.map(NetworkStore.Presence::server).orElse("-"))));
        })));
        cmd.addSub(SubCommand.of("transfer").aliases("send", "connect").permission("nexusnetwork.transfer").minArgs(1).executes(ctx -> {
            Player target = ctx.size() > 1 ? Bukkit.getPlayerExact(ctx.arg(1)) : ctx.isPlayer() ? ctx.player() : null;
            if (target == null) {
                msg.send(ctx.sender(), "error.need-player");
                return;
            }
            if (target != ctx.sender() && !ctx.sender().hasPermission("nexusnetwork.transfer.others")) {
                msg.send(ctx.sender(), "error.no-permission-others");
                return;
            }
            NetworkService.TransferResult r = net.transfer(target, ctx.arg(0));
            msg.send(ctx.sender(), "transfer." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("server", ctx.arg(0), "player", target.getName()));
            if (r == NetworkService.TransferResult.STARTED) {
                plugin.nexus().audit().record(ctx.sender(), plugin, "network.transfer", target.getName(), ctx.arg(0));
            }
        }).completes((s, a) -> a.length == 1 ? net.servers().stream().map(ServerInfo::id).toList() : a.length == 2 ? PlayerArgs.online(plugin, a[1]) : List.of()));
        cmd.addSub(SubCommand.of("broadcast").permission("nexusnetwork.broadcast").minArgs(1).executes(ctx -> async(plugin, () -> {
            boolean ok = net.publish("*", "network.broadcast", ctx.joined(0));
            main(plugin, () -> {
                if (ok) {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "network.broadcast", "*", ctx.joined(0));
                }
                msg.send(ctx.sender(), ok ? "info.broadcast-sent" : "error.send-failed");
            });
        })));
        cmd.addSub(SubCommand.of("maintenance").permission("nexusnetwork.maintenance").minArgs(1).executes(ctx -> async(plugin, () -> {
            boolean on = ctx.arg(0).equalsIgnoreCase("on");
            if (!on && !ctx.arg(0).equalsIgnoreCase("off")) {
                main(plugin, () -> msg.send(ctx.sender(), "error.on-off"));
                return;
            }
            String id = ctx.size() > 1 ? ctx.arg(1) : net.serverId();
            boolean ok = net.setMaintenance(id, on);
            main(plugin, () -> {
                if (ok) {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "network.maintenance", id, on ? "on" : "off");
                }
                msg.send(ctx.sender(), ok ? (on ? "info.maintenance-on" : "info.maintenance-off") : "error.unknown-server", Placeholders.of("server", id));
            });
        })).completes((s, a) -> a.length == 1 ? List.of("on", "off") : a.length == 2 ? net.servers().stream().map(ServerInfo::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("locks").permission("nexusnetwork.locks").executes(ctx -> async(plugin, () -> {
            try {
                var locks = net.store().locks();
                main(plugin, () -> {
                    msg.send(ctx.sender(), "info.locks-header", Placeholders.of("count", locks.size()));
                    for (var l : locks) {
                        msg.send(ctx.sender(), "info.lock-line", Placeholders.of("name", l.name(), "owner", l.owner(), "state", l.expired() ? "expired" : "held"));
                    }
                });
            } catch (SQLException e) {
                main(plugin, () -> msg.send(ctx.sender(), "error.send-failed"));
            }
        })));
        cmd.addSub(SubCommand.of("unlock").permission("nexusnetwork.locks").minArgs(1).executes(ctx -> async(plugin, () -> {
            boolean released;
            try {
                released = net.store().forceRelease(ctx.arg(0));
            } catch (SQLException e) {
                released = false;
            }
            boolean r = released;
            main(plugin, () -> {
                if (r) {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "network.unlock", ctx.arg(0), "");
                }
                msg.send(ctx.sender(), r ? "info.unlocked" : "error.no-such-lock", Placeholders.of("name", ctx.arg(0)));
            });
        })));
        cmd.addSub(SubCommand.of("reload").permission("nexusnetwork.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        return cmd;
    }
}
