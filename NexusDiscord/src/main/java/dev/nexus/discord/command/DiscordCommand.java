package dev.nexus.discord.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.discord.DiscordMessage;
import dev.nexus.discord.DiscordService;
import dev.nexus.discord.Formats;
import dev.nexus.discord.NexusDiscord;
import dev.nexus.discord.Target;
import dev.nexus.discord.transport.Transport;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/** /ndiscord (alias /nexusdiscord). Not /discord: that is DiscordSRV's command. */
public final class DiscordCommand {

    private DiscordCommand() {
    }

    public static void register(NexusDiscord plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "ndiscord", "ndiscord",
                List.of("nexusdiscord"), "nexusdiscord.use", plugin.messages());
        if (cmd == null) {
            return;
        }
        var msg = plugin.messages();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                link(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("link").aliases("linked").playerOnly().executes(ctx -> link(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("sync").aliases("roles").permission("nexusdiscord.use").playerOnly().executes(ctx -> {
            var sync = plugin.roleSync();
            if (!sync.enabled()) {
                plugin.messages().send(ctx.sender(), "sync.off");
                return;
            }
            sync.sync(ctx.player()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (r.skipped()) {
                    plugin.messages().send(ctx.sender(), "sync.not-linked");
                    return;
                }
                plugin.messages().send(ctx.sender(), "sync.done", dev.nexus.core.message.Placeholders.create()
                        .add("added", r.added()).add("removed", r.removed()).add("failed", r.failed()));
            }));
        }));
        cmd.addSub(SubCommand.of("syncall").permission("nexusdiscord.admin.sync").executes(ctx -> {
            plugin.roleSync().syncAll();
            plugin.nexus().audit().record(ctx.sender(), plugin, "discord.sync-all", "online players", "");
            plugin.messages().send(ctx.sender(), "sync.started");
        }));
        cmd.addSub(SubCommand.of("staff").aliases("note").permission("nexusdiscord.staff").minArgs(1).executes(ctx -> {
            DiscordService d = plugin.discord();
            if (!d.enabled("staff-note") || d.transportFor(d.target(plugin.settingsFile()
                    .getString("events.staff-note.channel", "staff"))) == null) {
                msg.send(ctx.sender(), "staff-disabled");
                return;
            }
            String name = ctx.sender().getName();
            UUID uuid = ctx.isPlayer() ? ctx.player().getUniqueId() : null;
            d.post("staff-note", d.base().put("player", name).put("message", ctx.joined(0))
                    .raw("avatar", uuid == null ? "" : d.avatar(uuid, name)));
            msg.send(ctx.sender(), "staff-sent");
        }));
        cmd.addSub(SubCommand.of("status").permission("nexusdiscord.admin.status").executes(ctx -> {
            DiscordService d = plugin.discord();
            StringBuilder channels = new StringBuilder();
            for (String c : d.channels()) {
                Transport t = d.transportFor(d.target(c));
                channels.append(channels.isEmpty() ? "" : ", ").append(c).append(" → ").append(t == null ? "-" : t.name());
            }
            String srv = d.discordSrv() == null ? "not installed" : d.discordSrv().ready() ? "connected" : "connecting";
            String error = d.lastError();
            msg.send(ctx.sender(), "status", Placeholders.create().add("transport", d.transportName()).add("mode", d.mode())
                    .add("discordsrv", srv).add("channels", channels.toString())
                    .add("sent", d.sent()).add("failed", d.failed()).add("dropped", d.dropped()).add("queued", d.queued())
                    .add("error", error == null || error.isEmpty() ? "-" : error));
        }));
        cmd.addSub(SubCommand.of("test").permission("nexusdiscord.admin.test").minArgs(1).executes(ctx -> {
            DiscordService d = plugin.discord();
            String channel = ctx.arg(0);
            Target target = d.target(channel);
            if (target == null) {
                msg.send(ctx.sender(), "unknown-channel", Placeholders.of("channel", channel,
                        "channels", String.join(", ", d.channels())));
                return;
            }
            Transport t = d.transportFor(target);
            if (t == null) {
                msg.send(ctx.sender(), "test-no-target", Placeholders.of("channel", channel, "transport", d.transportName()));
                return;
            }
            DiscordMessage m = plugin.formats().render("test", d.base().put("channel", channel)
                    .put("player", ctx.sender().getName()));
            d.send(channel, m);
            plugin.nexus().audit().record(ctx.sender(), plugin, "discord.test", channel, t.name());
            msg.send(ctx.sender(), "test-sent", Placeholders.of("channel", channel, "transport", t.name()));
        }).completes((s, a) -> a.length == 1 ? plugin.discord().channels() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusdiscord.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.nexus().audit().record(ctx.sender(), plugin, "discord.reload", "", "");
            msg.send(ctx.sender(), "reloaded", Placeholders.of("transport", plugin.discord().transportName()));
        }));
        plugin.nexus().commands().register(cmd);
    }

    /** Tells a player whether their Discord account is linked (looked up off the main thread). */
    static void link(NexusDiscord plugin, Player player) {
        var msg = plugin.messages();
        if (plugin.links() == null) {
            msg.send(player, "no-discordsrv");
            return;
        }
        UUID uuid = player.getUniqueId();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            String name = plugin.links().linkedName(uuid);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                plugin.cacheLink(uuid, name);
                if (!player.isOnline()) {
                    return;
                }
                if (name == null) {
                    msg.send(player, "not-linked");
                } else {
                    msg.send(player, "linked", Placeholders.of("discord", Formats.defuse(name)));
                }
            });
        });
    }
}
