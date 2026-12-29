package dev.nexus.achievements.command;

import dev.nexus.achievements.Achievement;
import dev.nexus.achievements.AchievementService;
import dev.nexus.achievements.NexusAchievements;
import dev.nexus.achievements.menu.AchievementsMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.List;

/** /achievements: menu, info, title, badge, and admin grant, revoke, progress, reload. */
public final class AchievementCommands {

    private AchievementCommands() {
    }

    public static void registerAll(NexusAchievements plugin) {
        MessageBundle msg = plugin.messages();
        AchievementService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "achievements", "achievements", List.of("ach", "advancements"), "nexusachievements.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new AchievementsMenu(plugin, AchievementsMenu.Mode.ALL).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("titles").playerOnly().executes(ctx -> new AchievementsMenu(plugin, AchievementsMenu.Mode.TITLES).open(ctx.player())));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> service.find(ctx.arg(0)).ifPresentOrElse(a -> {
            ctx.reply("info.header", Placeholders.of("achievement", a.name(), "category", a.category()));
            a.description().forEach(line -> ctx.sender().sendMessage(dev.nexus.core.message.TextFormatter.parse(line)));
            if (ctx.isPlayer()) {
                ctx.reply("info.progress", Placeholders.of("progress", String.valueOf(Math.min(a.amount(), service.progress(ctx.player().getUniqueId(), a.id()))),
                        "amount", String.valueOf(a.amount()), "state", service.done(ctx.player().getUniqueId(), a.id()) ? "done" : "open"));
            }
        }, () -> ctx.reply("error.unknown", Placeholders.of("achievement", ctx.arg(0))))).completes((s, args) -> args.length == 1 ? ids(service, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("title").playerOnly().minArgs(1).executes(ctx -> {
            String id = ctx.arg(0).equalsIgnoreCase("none") ? "" : ctx.arg(0);
            if (service.selectTitle(ctx.player(), id)) {
                ctx.reply(id.isEmpty() ? "title.cleared" : "title.set");
            } else {
                ctx.reply("title.not-available", Placeholders.of("achievement", ctx.arg(0)));
            }
        }).completes((s, args) -> args.length == 1 && s instanceof Player p ? service.titles(p.getUniqueId()).stream().map(Achievement::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("badge").playerOnly().minArgs(1).executes(ctx -> {
            String id = ctx.arg(0).equalsIgnoreCase("none") ? "" : ctx.arg(0);
            if (service.selectBadge(ctx.player(), id)) {
                ctx.reply(id.isEmpty() ? "badge.cleared" : "badge.set");
            } else {
                ctx.reply("badge.not-available", Placeholders.of("achievement", ctx.arg(0)));
            }
        }).completes((s, args) -> args.length == 1 && s instanceof Player p
                ? service.completed(p.getUniqueId()).stream().filter(a -> !a.badge().isBlank()).map(Achievement::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("grant").permission("nexusachievements.admin.players").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                ctx.reply("error.offline", Placeholders.of("player", ctx.arg(0)));
            } else if (service.grant(target, ctx.arg(1))) {
                ctx.reply("admin.granted", Placeholders.of("player", target.getName(), "achievement", ctx.arg(1)));
            } else {
                ctx.reply("admin.cannot", Placeholders.of("player", target.getName(), "achievement", ctx.arg(1)));
            }
        }).completes((s, args) -> args.length == 1 ? dev.nexus.core.command.PlayerArgs.online(plugin, args[0]) : args.length == 2 ? ids(service, args[1]) : List.of()));
        cmd.addSub(SubCommand.of("revoke").permission("nexusachievements.admin.players").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                ctx.reply("error.offline", Placeholders.of("player", ctx.arg(0)));
            } else if (service.revoke(target.getUniqueId(), ctx.arg(1))) {
                ctx.reply("admin.revoked", Placeholders.of("player", target.getName(), "achievement", ctx.arg(1)));
            } else {
                ctx.reply("admin.cannot", Placeholders.of("player", target.getName(), "achievement", ctx.arg(1)));
            }
        }).completes((s, args) -> args.length == 1 ? dev.nexus.core.command.PlayerArgs.online(plugin, args[0]) : args.length == 2 ? ids(service, args[1]) : List.of()));
        cmd.addSub(SubCommand.of("progress").permission("nexusachievements.admin.players").minArgs(3).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            var amount = ctx.intArg(2, 1, 1_000_000);
            if (target == null || amount.isEmpty()) {
                ctx.reply("error.offline", Placeholders.of("player", ctx.arg(0)));
            } else if (service.addProgress(target, ctx.arg(1), amount.getAsInt())) {
                ctx.reply("admin.progress", Placeholders.of("player", target.getName(), "achievement", ctx.arg(1)));
            } else {
                ctx.reply("admin.cannot", Placeholders.of("player", target.getName(), "achievement", ctx.arg(1)));
            }
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusachievements.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("info-reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static List<String> ids(AchievementService service, String typed) {
        String t = typed.toLowerCase(java.util.Locale.ROOT);
        return service.catalog().all().stream().map(Achievement::id).filter(i -> i.startsWith(t)).toList();
    }
}
