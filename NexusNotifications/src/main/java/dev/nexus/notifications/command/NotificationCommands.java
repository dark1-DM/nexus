package dev.nexus.notifications.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.notifications.NexusNotifications;
import dev.nexus.notifications.NotificationCategory;
import dev.nexus.notifications.menu.InboxMenu;
import dev.nexus.notifications.menu.SettingsMenu;

import java.util.List;
import java.util.Map;

/** Registers /notifications. Name and aliases come from config.yml under {@code commands.notifications}. */
public final class NotificationCommands {

    private NotificationCommands() {
    }

    public static void registerAll(NexusNotifications plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    static NexusCommand build(NexusNotifications plugin) {
        MessageBundle msg = plugin.messages();
        var service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "notifications", "notifications",
                List.of("notifs", "inbox"), "nexusnotifications.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new InboxMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("inbox").aliases("list").playerOnly().executes(ctx -> new InboxMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("settings").aliases("prefs").playerOnly().executes(ctx -> new SettingsMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("dnd").aliases("quiet").playerOnly().executes(ctx -> {
            boolean now = !service.dndSwitch(ctx.player().getUniqueId());
            service.setDnd(ctx.player().getUniqueId(), now);
            msg.send(ctx.player(), now ? "info.dnd-on" : "info.dnd-off");
        }));
        cmd.addSub(SubCommand.of("clear").playerOnly().executes(ctx ->
                service.store().clear(ctx.player().getUniqueId()).thenRun(() ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> msg.send(ctx.player(), "info.cleared")))));
        cmd.addSub(SubCommand.of("send").permission("nexusnotifications.admin.send").minArgs(3).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> {
                    String category = ctx.arg(1).toLowerCase();
                    if (service.category(category).isEmpty()) {
                        msg.send(ctx.sender(), "error.unknown-category", Placeholders.of("category", category));
                        return;
                    }
                    // the whole text was typed by staff, so none of it is read as MiniMessage
                    service.notify(uuid, category, "<text>", Map.of("text", ctx.joined(2))).thenAccept(outcome ->
                            plugin.getServer().getScheduler().runTask(plugin, () ->
                                    msg.send(ctx.sender(), "info.sent", Placeholders.of("player", name, "outcome", outcome.name().toLowerCase()))));
                })).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0])
                : args.length == 2 ? service.categories().stream().map(NotificationCategory::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusnotifications.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        return cmd;
    }
}
