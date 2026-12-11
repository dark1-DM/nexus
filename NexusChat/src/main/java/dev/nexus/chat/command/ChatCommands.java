package dev.nexus.chat.command;

import dev.nexus.chat.ChatChannel;
import dev.nexus.chat.ChatService;
import dev.nexus.chat.NexusChat;
import dev.nexus.chat.menu.ChannelsMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /channel, /msg, /reply, /ignore, /unignore, /socialspy, /chat reload. */
public final class ChatCommands {

    private ChatCommands() {
    }

    public static void registerAll(NexusChat plugin) {
        MessageBundle msg = plugin.messages();
        ChatService service = plugin.service();
        var commands = plugin.nexus().commands();

        NexusCommand channel = commands.create(plugin, plugin.settingsFile(), "channel", "channel", List.of("ch"), "nexuschat.use", msg);
        if (channel != null) {
            channel.defaultAction(ctx -> {
                if (ctx.isPlayer()) {
                    new ChannelsMenu(plugin).open(ctx.player());
                } else {
                    channel.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                }
            });
            channel.addSub(SubCommand.of("list").executes(ctx -> {
                for (ChatChannel c : service.channels()) {
                    if (!ctx.isPlayer() || service.canUse(ctx.player(), c)) {
                        ctx.reply("channel.entry", Placeholders.of("channel", c.id(), "label", c.label()));
                    }
                }
            }));
            channel.addSub(SubCommand.of("mute").playerOnly().minArgs(1).executes(ctx -> {
                var c = service.channel(ctx.arg(0));
                if (c.isEmpty() || !service.canUse(ctx.player(), c.get())) {
                    ctx.reply("channel.unknown", Placeholders.of("channel", ctx.arg(0)));
                } else {
                    boolean off = service.toggleHidden(ctx.player(), c.get().id());
                    ctx.reply(off ? "channel.hidden" : "channel.shown", Placeholders.of("channel", c.get().label()));
                }
            }).completes((s, args) -> args.length == 1 ? channelIds(service, s) : List.of()));
            channel.addSub(SubCommand.of("reload").permission("nexuschat.admin.reload").executes(ctx -> {
                plugin.reload();
                ctx.reply("info.reloaded");
            }));
            channel.fallback(ctx -> {
                if (!ctx.isPlayer()) {
                    return;
                }
                if (service.setActive(ctx.player(), ctx.arg(0))) {
                    ctx.reply("channel.switched", Placeholders.of("channel", service.channel(ctx.arg(0)).get().label()));
                } else {
                    ctx.reply("channel.unknown", Placeholders.of("channel", ctx.arg(0)));
                }
            }, (s, args) -> args.length == 1 ? channelIds(service, s) : List.of());
            commands.register(channel);
        }

        NexusCommand whisper = commands.create(plugin, plugin.settingsFile(), "msg", "msg", List.of("tell", "w", "whisper"), "nexuschat.whisper", msg);
        if (whisper != null) {
            whisper.defaultAction(ctx -> ctx.reply("whisper.usage"));
            whisper.fallback(ctx -> {
                if (!ctx.isPlayer()) {
                    return;
                }
                if (ctx.size() < 2) {
                    ctx.reply("whisper.usage");
                    return;
                }
                Player to = plugin.getServer().getPlayerExact(ctx.arg(0));
                if (to == null) {
                    ctx.reply("whisper.offline", Placeholders.of("player", ctx.arg(0)));
                    return;
                }
                report(plugin, ctx.player(), to.getName(), service.whisper(ctx.player(), to, ctx.joined(1)));
            }, (s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
            commands.register(whisper);
        }

        NexusCommand reply = commands.create(plugin, plugin.settingsFile(), "reply", "reply", List.of("r"), "nexuschat.whisper", msg);
        if (reply != null) {
            reply.defaultAction(ctx -> ctx.reply("whisper.usage-reply"));
            reply.fallback(ctx -> {
                if (!ctx.isPlayer()) {
                    return;
                }
                var target = service.replyTarget(ctx.player());
                if (target.isEmpty()) {
                    ctx.reply("whisper.nobody");
                    return;
                }
                report(plugin, ctx.player(), target.get().getName(), service.whisper(ctx.player(), target.get(), ctx.joined(0)));
            }, (s, args) -> List.of());
            commands.register(reply);
        }

        NexusCommand spy = commands.create(plugin, plugin.settingsFile(), "socialspy", "socialspy", List.of("spy"), "nexuschat.spy", msg);
        if (spy != null) {
            spy.defaultAction(ctx -> {
                if (ctx.isPlayer()) {
                    ctx.reply(service.toggleSpy(ctx.player()) ? "spy.on" : "spy.off");
                }
            });
            commands.register(spy);
        }

        NexusCommand ignore = commands.create(plugin, plugin.settingsFile(), "ignore", "ignore", List.of(), "nexuschat.use", msg);
        if (ignore != null) {
            ignore.defaultAction(ctx -> ctx.reply("ignore.usage"));
            ignore.fallback(ctx -> {
                if (!ctx.isPlayer()) {
                    return;
                }
                var list = plugin.getServer().getServicesManager().load(dev.nexus.core.social.BlockList.class);
                if (list == null) {
                    ctx.reply("ignore.unavailable");
                    return;
                }
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> {
                    if (uuid.equals(ctx.player().getUniqueId())) {
                        return;
                    }
                    list.block(ctx.player().getUniqueId(), uuid, name).thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () ->
                            ctx.reply("ignore.done", Placeholders.of("player", name))));
                });
            }, (s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
            commands.register(ignore);
        }
    }

    private static List<String> channelIds(ChatService service, org.bukkit.command.CommandSender s) {
        return service.channels().stream().filter(c -> !(s instanceof Player p) || service.canUse(p, c)).map(ChatChannel::id).toList();
    }

    private static void report(NexusChat plugin, Player from, String target, ChatService.WhisperResult r) {
        if (r != ChatService.WhisperResult.OK) {
            plugin.messages().send(from, "whisper." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("player", target));
        }
    }
}
