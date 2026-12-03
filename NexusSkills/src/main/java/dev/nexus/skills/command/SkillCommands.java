package dev.nexus.skills.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.skills.NexusSkills;
import dev.nexus.skills.PlayerSkills;
import dev.nexus.skills.Skill;
import dev.nexus.skills.SkillRepository;
import dev.nexus.skills.SkillService;
import dev.nexus.skills.menu.SkillMenu;
import dev.nexus.skills.menu.SkillsMenu;
import dev.nexus.skills.menu.StatsMenu;
import dev.nexus.skills.menu.TopMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /skills (aliases /skill, /nskills). Name and aliases come from config.yml. */
public final class SkillCommands {

    private static final String ADMIN_XP = "nexusskills.admin.xp";
    private static final String ADMIN_RESET = "nexusskills.admin.reset";
    private static final String OTHERS = "nexusskills.stats.others";

    private SkillCommands() {
    }

    public static void registerAll(NexusSkills plugin) {
        plugin.nexus().commands().register(skills(plugin));
    }

    static NexusCommand skills(NexusSkills plugin) {
        // While AuraSkills owns skills it keeps /skills and /skill; NexusSkills is only /nskills (as documented).
        NexusCommand cmd = plugin.skills().handedOver()
                ? plugin.nexus().commands().create(plugin, null, "skills", "nskills", List.of(), "nexusskills.use", plugin.messages())
                : plugin.nexus().commands().create(plugin, plugin.settingsFile(), "skills", "skills",
                List.of("skill", "nskills"), "nexusskills.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        var msg = plugin.messages();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new SkillsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        // /skills <skill> opens that skill's level path.
        cmd.fallback(ctx -> {
            Skill skill = plugin.catalog().get(ctx.arg(0));
            if (skill == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "command.unknown-subcommand", Placeholders.of("label", ctx.label()));
                return;
            }
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            new SkillMenu(plugin, ctx.player(), skill).open(ctx.player());
        }, (sender, args) -> args.length == 1 ? plugin.catalog().ids() : List.of());
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly()
                .executes(ctx -> new SkillsMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("info").aliases("view").executes(ctx -> {
            if (ctx.size() == 0) {
                if (!ctx.isPlayer()) {
                    cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                    return;
                }
                info(plugin, ctx.sender(), ctx.player());
                return;
            }
            if (!plugin.nexus().permissions().has(ctx.sender(), OTHERS)) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            info(plugin, ctx.sender(), target);
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, OTHERS)
                ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("top").aliases("leaderboard", "lb").executes(ctx -> {
            String board = ctx.size() >= 1 ? ctx.arg(0).toLowerCase(Locale.ROOT) : SkillService.POWER;
            if (!board.equals(SkillService.POWER) && plugin.catalog().get(board) == null) {
                msg.send(ctx.sender(), "error.unknown-skill", Placeholders.of("skill", ctx.arg(0)));
                return;
            }
            if (ctx.isPlayer()) {
                new TopMenu(plugin, ctx.player(), board).open(ctx.player());
                return;
            }
            List<SkillRepository.TopEntry> rows = plugin.skills().board(board);
            msg.send(ctx.sender(), "leaderboard.header", Placeholders.create().parsed("board",
                    board.equals(SkillService.POWER) ? msg.file().getString("leaderboard.power", "Power level")
                            : plugin.catalog().get(board).name()));
            for (int i = 0; i < Math.min(10, rows.size()); i++) {
                var e = rows.get(i);
                msg.send(ctx.sender(), "leaderboard.line", Placeholders.create().add("rank", i + 1).add("player", e.name())
                        .add("level", e.level()).add("total_xp", SkillService.format(e.total())));
            }
        }).completes((sender, args) -> args.length == 1 ? boards(plugin) : List.of()));
        cmd.addSub(SubCommand.of("stats").aliases("statistics").playerOnly().executes(ctx -> {
            Player viewer = ctx.player();
            if (ctx.size() == 0) {
                new StatsMenu(plugin, viewer, viewer.getUniqueId(), viewer.getName()).open(viewer);
                return;
            }
            if (!plugin.nexus().permissions().has(viewer, OTHERS)) {
                plugin.nexus().coreMessages().send(viewer, "general.no-permission");
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), viewer, ctx.arg(0), (uuid, name) -> {
                if (viewer.isOnline()) {
                    new StatsMenu(plugin, viewer, uuid, name).open(viewer);
                }
            });
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, OTHERS)
                ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("server").aliases("totals").permission("nexusskills.admin.stats").executes(ctx -> {
            CommandSender sender = ctx.sender();
            plugin.skills().repository().totals().whenComplete((rows, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (err != null) {
                    msg.send(sender, "error.database");
                    return;
                }
                msg.send(sender, "server-stats.header");
                for (var r : rows) {
                    Skill s = plugin.catalog().get(r.skill());
                    msg.send(sender, "server-stats.line", Placeholders.create().parsed("skill", s == null ? r.skill() : s.name())
                            .add("players", r.players()).add("total_xp", SkillService.format(Math.round(r.totalXp())))
                            .add("highest", r.highest()).add("average", String.format(Locale.ROOT, "%.1f", r.averageLevel())));
                }
            }));
        }));
        cmd.addSub(SubCommand.of("xp").permission(ADMIN_XP).minArgs(4).executes(ctx -> {
            String op = ctx.arg(0).toLowerCase(Locale.ROOT);
            Player target = plugin.getServer().getPlayerExact(ctx.arg(1));
            Skill skill = plugin.catalog().get(ctx.arg(2));
            var amount = ctx.doubleArg(3, 0, 1_000_000_000);
            if (!op.equals("give") && !op.equals("take")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), sub(cmd, "xp"));
                return;
            }
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(1)));
                return;
            }
            if (skill == null) {
                msg.send(ctx.sender(), "error.unknown-skill", Placeholders.of("skill", ctx.arg(2)));
                return;
            }
            if (amount.isEmpty()) {
                msg.send(ctx.sender(), "error.bad-number", Placeholders.of("value", ctx.arg(3)));
                return;
            }
            if (plugin.skills().handedOver()) {
                msg.send(ctx.sender(), "error.handed-over");
                return;
            }
            if (!plugin.skills().isLoaded(target.getUniqueId())) {
                msg.send(ctx.sender(), "error.not-loaded");
                return;
            }
            double value = amount.getAsDouble();
            if (op.equals("give")) {
                plugin.skills().addXp(target, skill, value, "COMMAND", true);
            } else {
                value = plugin.skills().takeXp(target, skill, value);
            }
            Placeholders ph = plugin.skills().placeholders(skill, plugin.skills().level(target.getUniqueId(), skill))
                    .add("player", target.getName()).add("amount", SkillService.format(value));
            msg.send(ctx.sender(), op.equals("give") ? "admin.xp-given" : "admin.xp-taken", ph);
            plugin.nexus().audit().record(ctx.sender(), plugin, "skills.xp." + op, target.getName(),
                    skill.id() + " " + SkillService.format(value));
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> List.of("give", "take");
            case 2 -> PlayerArgs.online(plugin, args[1]);
            case 3 -> plugin.catalog().ids();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("setlevel").permission(ADMIN_XP).minArgs(3).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            Skill skill = plugin.catalog().get(ctx.arg(1));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            if (skill == null) {
                msg.send(ctx.sender(), "error.unknown-skill", Placeholders.of("skill", ctx.arg(1)));
                return;
            }
            var level = ctx.intArg(2, 1, skill.maxLevel());
            if (level.isEmpty()) {
                msg.send(ctx.sender(), "error.bad-level", Placeholders.of("max", skill.maxLevel()));
                return;
            }
            if (plugin.skills().handedOver()) {
                msg.send(ctx.sender(), "error.handed-over");
                return;
            }
            if (!plugin.skills().setLevel(target, skill, level.getAsInt())) {
                msg.send(ctx.sender(), "error.not-loaded");
                return;
            }
            msg.send(ctx.sender(), "admin.level-set", plugin.skills().placeholders(skill, level.getAsInt()).add("player", target.getName()));
            plugin.nexus().audit().record(ctx.sender(), plugin, "skills.setlevel", target.getName(), skill.id() + " " + level.getAsInt());
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> PlayerArgs.online(plugin, args[0]);
            case 2 -> plugin.catalog().ids();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("reset").permission(ADMIN_RESET).minArgs(1).executes(ctx -> {
            Skill skill = ctx.size() >= 2 ? plugin.catalog().get(ctx.arg(1)) : null;
            if (ctx.size() >= 2 && skill == null) {
                msg.send(ctx.sender(), "error.unknown-skill", Placeholders.of("skill", ctx.arg(1)));
                return;
            }
            CommandSender sender = ctx.sender();
            PlayerArgs.resolve(plugin, plugin.nexus(), sender, ctx.arg(0), (uuid, name) ->
                    plugin.skills().reset(uuid, skill).whenComplete((v, err) -> {
                        if (err != null) {
                            msg.send(sender, "error.database");
                            return;
                        }
                        msg.send(sender, skill == null ? "admin.reset-all" : "admin.reset-skill",
                                Placeholders.create().add("player", name).parsed("skill", skill == null ? "" : skill.name()));
                        plugin.nexus().audit().record(sender, plugin, "skills.reset", name, skill == null ? "all" : skill.id());
                    }));
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> PlayerArgs.online(plugin, args[0]);
            case 2 -> plugin.catalog().ids();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusskills.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.catalog().size()));
        }));
        return cmd;
    }

    private static SubCommand sub(NexusCommand cmd, String name) {
        return cmd.subCommands().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    private static void info(NexusSkills plugin, CommandSender sender, Player target) {
        var msg = plugin.messages();
        msg.send(sender, "info.header", Placeholders.create().add("player", target.getName())
                .add("power", plugin.skills().powerLevel(target.getUniqueId())));
        PlayerSkills d = plugin.skills().data(target.getUniqueId());
        for (Skill s : plugin.catalog().all()) {
            int level = plugin.skills().level(target.getUniqueId(), s);
            boolean max = level >= s.maxLevel();
            msg.send(sender, "info.line", plugin.skills().placeholders(s, level)
                    .add("xp", SkillService.format(plugin.skills().xp(target.getUniqueId(), s)))
                    .add("needed", max ? "-" : String.valueOf(s.xpFor(level)))
                    .add("percent", d == null || plugin.skills().handedOver() ? "0" : plugin.skills().percent(s, d.get(s.id()))));
        }
    }

    private static List<String> boards(NexusSkills plugin) {
        List<String> out = new ArrayList<>();
        out.add(SkillService.POWER);
        out.addAll(plugin.catalog().ids());
        return out;
    }
}
