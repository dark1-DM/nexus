package dev.nexus.mail.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mail.Mail;
import dev.nexus.mail.MailResult;
import dev.nexus.mail.MailService;
import dev.nexus.mail.NexusMail;
import dev.nexus.mail.menu.MailMenus;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Registers /mail. Name and aliases come from config.yml under {@code commands.mail}. */
public final class MailCommands {

    private MailCommands() {
    }

    public static void registerAll(NexusMail plugin) {
        plugin.nexus().commands().register(mail(plugin));
    }

    /** Reports a result on the main thread (immediately when already there). */
    static void report(NexusMail plugin, CommandSender sender, CompletableFuture<MailResult> future, Placeholders ph) {
        future.thenAccept(result -> {
            Runnable run = () -> {
                if (!result.success()) {
                    plugin.messages().send(sender, result.messageKey(), ph);
                    if (sender instanceof Player p) {
                        plugin.nexus().sounds().play(p, "error");
                    }
                }
            };
            if (plugin.getServer().isPrimaryThread()) {
                run.run();
            } else {
                plugin.getServer().getScheduler().runTask(plugin, run);
            }
        });
    }

    private static Optional<Mail> mailArg(NexusMail plugin, Player player, String arg) {
        try {
            long id = Long.parseLong(arg.replace("#", ""));
            return plugin.mail().find(player.getUniqueId(), id);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    static NexusCommand mail(NexusMail plugin) {
        NexusAPI nexus = plugin.nexus();
        MailService mail = plugin.mail();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "mail", "mail", List.of("nmail", "post"), "nexusmail.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                MailMenus.openInbox(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("inbox").aliases("menu", "gui").playerOnly().executes(ctx -> MailMenus.openInbox(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("compose").aliases("write", "new").permission("nexusmail.command.send").playerOnly().executes(ctx -> {
            if (ctx.size() > 0) {
                PlayerArgs.resolve(plugin, nexus, ctx.sender(), ctx.arg(0), (uuid, name) -> {
                    mail.draft(ctx.player().getUniqueId()).recipient(uuid, name);
                    MailMenus.openCompose(plugin, ctx.player(), null);
                });
            } else {
                MailMenus.openCompose(plugin, ctx.player(), null);
            }
        }).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("send").permission("nexusmail.command.send").playerOnly().minArgs(2).executes(ctx ->
                PlayerArgs.resolve(plugin, nexus, ctx.sender(), ctx.arg(0), (uuid, name) ->
                        report(plugin, ctx.player(), mail.send(ctx.player(), uuid, name, ctx.joined(1), 0, Map.of()),
                                Placeholders.of("player", name, "max", mail.settings().maxMessageLength()))))
                .completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("list").aliases("ls").permission("nexusmail.use").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            if (!mail.isLoaded(p.getUniqueId())) {
                msg.send(p, "error.not-loaded");
                return;
            }
            List<Mail> inbox = mail.inbox(p.getUniqueId());
            msg.send(p, "info.list-header", Placeholders.of("count", inbox.size(), "unread", mail.unread(p.getUniqueId())));
            SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
            for (Mail m : inbox.subList(0, Math.min(15, inbox.size()))) {
                msg.send(p, "info.list-entry", Placeholders.create().add("id", m.id()).add("player", m.senderName())
                        .add("time", fmt.format(new Date(m.sentAt()))).add("flag", m.unread() ? "NEW" : m.hasUnclaimed() ? "GIFT" : "")
                        .add("preview", preview(m.message(), 30)));
            }
        }));
        cmd.addSub(SubCommand.of("read").permission("nexusmail.use").playerOnly().minArgs(1).executes(ctx -> {
            Optional<Mail> m = mailArg(plugin, ctx.player(), ctx.arg(0));
            if (m.isEmpty()) {
                msg.send(ctx.player(), "error.mail-not-found");
                return;
            }
            mail.markRead(ctx.player(), m.get());
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
            msg.send(ctx.player(), "info.read", Placeholders.create().add("id", m.get().id()).add("player", m.get().senderName())
                    .add("time", fmt.format(new Date(m.get().sentAt()))).add("text", m.get().message()));
            if (m.get().hasAttachments()) {
                msg.send(ctx.player(), "info.read-attachments", Placeholders.create()
                        .add("money", m.get().money() > 0 ? nexus.economy().format(m.get().money()) : "-")
                        .add("items", m.get().items().size()).add("state", m.get().claimed() ? "claimed" : "waiting")
                        .add("id", m.get().id()));
            }
        }).completes((sender, args) -> args.length == 1 && sender instanceof Player p
                ? mail.inbox(p.getUniqueId()).stream().map(m -> String.valueOf(m.id())).limit(20).toList() : List.of()));
        cmd.addSub(SubCommand.of("claim").aliases("collect").permission("nexusmail.use").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            if (ctx.arg(0).equalsIgnoreCase("all")) {
                // One mail per tick keeps claims separate (each checks the inventory space on its own).
                List<Mail> waiting = mail.inbox(p.getUniqueId()).stream().filter(Mail::hasUnclaimed).toList();
                if (waiting.isEmpty()) {
                    msg.send(p, "error.nothing-to-claim");
                    return;
                }
                claimNext(plugin, p, waiting, 0);
                return;
            }
            Optional<Mail> m = mailArg(plugin, p, ctx.arg(0));
            if (m.isEmpty()) {
                msg.send(p, "error.mail-not-found");
                return;
            }
            report(plugin, p, mail.claim(p, m.get().id()), Placeholders.create());
        }).completes((sender, args) -> args.length == 1 ? List.of("all") : List.of()));
        cmd.addSub(SubCommand.of("delete").aliases("remove").permission("nexusmail.use").playerOnly().minArgs(1).executes(ctx -> {
            Optional<Mail> m = mailArg(plugin, ctx.player(), ctx.arg(0));
            if (m.isEmpty()) {
                msg.send(ctx.player(), "error.mail-not-found");
                return;
            }
            CompletableFuture<MailResult> f = mail.delete(ctx.player(), m.get().id());
            report(plugin, ctx.player(), f, Placeholders.create());
            f.thenAccept(r -> {
                if (r.success()) {
                    runMain(plugin, () -> msg.send(ctx.player(), "mail.deleted", Placeholders.of("id", m.get().id())));
                }
            });
        }));
        cmd.addSub(SubCommand.of("clear").permission("nexusmail.use").playerOnly().executes(ctx ->
                mail.clearFinished(ctx.player()).thenAccept(count -> runMain(plugin,
                        () -> msg.send(ctx.player(), "mail.cleared", Placeholders.of("count", count))))));
        cmd.addSub(SubCommand.of("block").permission("nexusmail.command.block").playerOnly().minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, nexus, ctx.sender(), ctx.arg(0), (uuid, name) -> {
                    if (uuid.equals(ctx.player().getUniqueId())) {
                        msg.send(ctx.player(), "error.self");
                        return;
                    }
                    mail.block(ctx.player().getUniqueId(), uuid, name).thenRun(() -> runMain(plugin,
                            () -> msg.send(ctx.player(), "mail.blocked", Placeholders.of("player", name))));
                })).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("unblock").permission("nexusmail.command.block").playerOnly().minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, nexus, ctx.sender(), ctx.arg(0), (uuid, name) ->
                        mail.unblock(ctx.player().getUniqueId(), uuid).thenRun(() -> runMain(plugin,
                                () -> msg.send(ctx.player(), "mail.unblocked", Placeholders.of("player", name)))))));
        cmd.addSub(SubCommand.of("blocks").aliases("blocked").permission("nexusmail.command.block").playerOnly()
                .executes(ctx -> MailMenus.openBlocks(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("sendall").aliases("broadcast").permission("nexusmail.admin.sendall").minArgs(1).executes(ctx -> {
            String text = ctx.joined(0);
            nexus.players().allRecords().thenAccept(records -> runMain(plugin, () -> {
                List<UUID> ids = records.stream().map(r -> r.uuid()).toList();
                mail.sendAll(ids, text).thenAccept(count -> runMain(plugin, () -> {
                    msg.send(ctx.sender(), "mail.sendall-done", Placeholders.of("count", count));
                    nexus.audit().record(ctx.sender(), plugin, "mail.sendall", String.valueOf(count), text);
                }));
            }));
        }));
        cmd.addSub(SubCommand.of("purge").permission("nexusmail.admin.purge").executes(ctx ->
                mail.purge().thenAccept(p -> runMain(plugin, () -> msg.send(ctx.sender(), "mail.purged",
                        Placeholders.of("deleted", p.deleted(), "returned", p.returned()))))));
        cmd.addSub(SubCommand.of("reload").permission("nexusmail.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        return cmd;
    }

    private static void claimNext(NexusMail plugin, Player p, List<Mail> waiting, int index) {
        if (index >= waiting.size() || !p.isOnline()) {
            return;
        }
        plugin.mail().claim(p, waiting.get(index).id()).thenAccept(result -> runMain(plugin, () -> {
            if (!result.success()) {
                plugin.messages().send(p, result.messageKey());
                if (result == MailResult.NO_SPACE) {
                    return; // stop at the first mail that doesn't fit
                }
            }
            claimNext(plugin, p, waiting, index + 1);
        }));
    }

    static void runMain(NexusMail plugin, Runnable task) {
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    static String preview(String text, int max) {
        String flat = text.replace('\n', ' ');
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
