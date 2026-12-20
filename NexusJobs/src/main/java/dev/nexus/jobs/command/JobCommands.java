package dev.nexus.jobs.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobActions;
import dev.nexus.jobs.JobEditor;
import dev.nexus.jobs.JobRepository;
import dev.nexus.jobs.JobService;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.jobs.PlayerJobs;
import dev.nexus.jobs.importer.JobsRebornImporter;
import dev.nexus.jobs.menu.EditorMenu;
import dev.nexus.jobs.menu.JobEditorMenu;
import dev.nexus.jobs.menu.JobMenu;
import dev.nexus.jobs.menu.JobsMenu;
import dev.nexus.jobs.menu.StatsMenu;
import dev.nexus.jobs.menu.TopMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /jobs (aliases /job, /njobs). Name and aliases come from config.yml. While Jobs Reborn owns jobs, only /njobs is
 * registered so Jobs Reborn keeps /jobs.
 */
public final class JobCommands {

    private static final String OTHERS = "nexusjobs.stats.others";

    private JobCommands() {
    }

    public static void registerAll(NexusJobs plugin) {
        plugin.nexus().commands().register(jobs(plugin));
    }

    static NexusCommand jobs(NexusJobs plugin) {
        NexusCommand cmd = plugin.jobs().handedOver()
                ? plugin.nexus().commands().create(plugin, null, "jobs", "njobs", List.of(), "nexusjobs.use", plugin.messages())
                : plugin.nexus().commands().create(plugin, plugin.settingsFile(), "jobs", "jobs", List.of("job", "njobs"),
                "nexusjobs.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        var msg = plugin.messages();
        var core = plugin.nexus().coreMessages();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new JobsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        // /jobs <job> opens that job's details.
        cmd.fallback(ctx -> {
            Job job = plugin.catalog().get(ctx.arg(0));
            if (job == null) {
                core.send(ctx.sender(), "command.unknown-subcommand", Placeholders.of("label", ctx.label()));
                return;
            }
            if (!ctx.isPlayer()) {
                core.send(ctx.sender(), "general.player-only");
                return;
            }
            new JobMenu(plugin, ctx.player(), job).open(ctx.player());
        }, (sender, args) -> args.length == 1 ? plugin.catalog().ids() : List.of());
        cmd.addSub(SubCommand.of("browse").aliases("menu", "gui", "list").playerOnly()
                .executes(ctx -> new JobsMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("join").playerOnly().minArgs(1).executes(ctx -> {
            Job job = plugin.catalog().get(ctx.arg(0));
            if (job == null) {
                msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(0)));
                return;
            }
            JobActions.join(plugin, ctx.player(), job);
        }).completes((sender, args) -> args.length == 1 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("leave").playerOnly().minArgs(1).executes(ctx -> {
            Job job = plugin.catalog().get(ctx.arg(0));
            if (job == null) {
                msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(0)));
                return;
            }
            JobActions.leave(plugin, ctx.player(), job);
        }).completes((sender, args) -> args.length == 1 && sender instanceof Player p
                ? plugin.jobs().activeJobs(p.getUniqueId()).stream().map(Job::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("leaveall").playerOnly().executes(ctx -> {
            int left = 0;
            for (Job job : plugin.jobs().activeJobs(ctx.player().getUniqueId())) {
                if (JobActions.leave(plugin, ctx.player(), job)) {
                    left++;
                }
            }
            msg.send(ctx.sender(), "leave.all-done", Placeholders.of("count", left));
        }));
        cmd.addSub(SubCommand.of("info").aliases("view").executes(ctx -> {
            if (ctx.size() == 0) {
                if (!ctx.isPlayer()) {
                    cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                    return;
                }
                info(plugin, ctx.sender(), ctx.player(), ctx.label());
                return;
            }
            if (!plugin.nexus().permissions().has(ctx.sender(), OTHERS)) {
                core.send(ctx.sender(), "general.no-permission");
                return;
            }
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            info(plugin, ctx.sender(), target, ctx.label());
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, OTHERS)
                ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("top").aliases("leaderboard", "lb").executes(ctx -> {
            String board = ctx.size() >= 1 ? ctx.arg(0).toLowerCase(Locale.ROOT) : JobService.EARNED;
            if (!board.equals(JobService.EARNED) && plugin.catalog().get(board) == null) {
                msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(0)));
                return;
            }
            if (ctx.isPlayer()) {
                new TopMenu(plugin, ctx.player(), board).open(ctx.player());
                return;
            }
            List<JobRepository.TopEntry> rows = plugin.jobs().board(board);
            Job j = plugin.catalog().get(board);
            msg.send(ctx.sender(), "leaderboard.header", Placeholders.create().parsed("board",
                    j == null ? msg.file().getString("leaderboard.earned", "Money earned") : j.name()));
            for (int i = 0; i < Math.min(10, rows.size()); i++) {
                var e = rows.get(i);
                msg.send(ctx.sender(), "leaderboard.line", Placeholders.create().add("rank", i + 1).add("player", e.name())
                        .add("level", e.level()).add("value", j == null ? plugin.nexus().economy().format(e.value())
                                : JobService.format(e.value()) + " XP"));
            }
        }).completes((sender, args) -> {
            if (args.length != 1) {
                return List.of();
            }
            List<String> out = new ArrayList<>(plugin.catalog().ids());
            out.add(JobService.EARNED);
            return out;
        }));
        cmd.addSub(SubCommand.of("salary").aliases("claim").playerOnly()
                .executes(ctx -> plugin.jobs().claimSalary(ctx.player(), true)));
        cmd.addSub(SubCommand.of("stats").aliases("statistics").playerOnly().executes(ctx -> {
            Player viewer = ctx.player();
            if (ctx.size() == 0) {
                new StatsMenu(plugin, viewer, viewer.getUniqueId(), viewer.getName()).open(viewer);
                return;
            }
            if (!plugin.nexus().permissions().has(viewer, OTHERS)) {
                core.send(viewer, "general.no-permission");
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), viewer, ctx.arg(0), (uuid, name) -> {
                if (viewer.isOnline()) {
                    new StatsMenu(plugin, viewer, uuid, name).open(viewer);
                }
            });
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, OTHERS)
                ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("server").aliases("totals").permission("nexusjobs.admin.stats").executes(ctx -> {
            CommandSender sender = ctx.sender();
            plugin.jobs().repository().totals().whenComplete((rows, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (err != null) {
                    msg.send(sender, "error.database");
                    return;
                }
                msg.send(sender, "server-stats.header");
                for (var r : rows) {
                    Job j = plugin.catalog().get(r.job());
                    msg.send(sender, "server-stats.line", Placeholders.create().parsed("job", j == null ? r.job() : j.name())
                            .add("members", r.members()).add("players", r.players()).add("highest", r.highest())
                            .add("average", String.format(Locale.ROOT, "%.1f", r.averageLevel()))
                            .add("earned", plugin.nexus().economy().format(r.earned())));
                }
            }));
        }));
        adminCommands(plugin, cmd);
        return cmd;
    }

    private static void adminCommands(NexusJobs plugin, NexusCommand cmd) {
        var msg = plugin.messages();
        var core = plugin.nexus().coreMessages();
        cmd.addSub(SubCommand.of("xp").permission("nexusjobs.admin.xp").minArgs(4).executes(ctx -> {
            String op = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (!op.equals("give") && !op.equals("take")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), sub(cmd, "xp"));
                return;
            }
            Player target = plugin.getServer().getPlayerExact(ctx.arg(1));
            Job job = plugin.catalog().get(ctx.arg(2));
            Double amount = parse(ctx.arg(3));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(1)));
                return;
            }
            if (job == null) {
                msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(2)));
                return;
            }
            if (amount == null || amount <= 0) {
                msg.send(ctx.sender(), "error.bad-number", Placeholders.of("value", ctx.arg(3)));
                return;
            }
            if (!plugin.jobs().isLoaded(target.getUniqueId())) {
                msg.send(ctx.sender(), "error.not-loaded");
                return;
            }
            Placeholders ph = Placeholders.create().add("player", target.getName()).parsed("job", job.name());
            if (op.equals("give")) {
                plugin.jobs().giveXp(target, job, amount);
                msg.send(ctx.sender(), "admin.xp-given", ph.add("amount", JobService.format(amount))
                        .add("level", plugin.jobs().level(target.getUniqueId(), job)));
            } else {
                double taken = plugin.jobs().takeXp(target, job, amount);
                msg.send(ctx.sender(), "admin.xp-taken", ph.add("amount", JobService.format(taken)));
            }
            plugin.nexus().audit().record(ctx.sender(), plugin, "job-xp-" + op, target.getName(),
                    job.id() + " " + JobService.format(amount));
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> List.of("give", "take");
            case 2 -> PlayerArgs.online(plugin, args[1]);
            case 3 -> plugin.catalog().ids();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("setlevel").permission("nexusjobs.admin.xp").minArgs(3).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            Job job = plugin.catalog().get(ctx.arg(1));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            if (job == null) {
                msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(1)));
                return;
            }
            int level;
            try {
                level = Integer.parseInt(ctx.arg(2));
            } catch (NumberFormatException e) {
                level = -1;
            }
            if (level < 1 || level > job.maxLevel()) {
                msg.send(ctx.sender(), "error.bad-level", Placeholders.of("max", job.maxLevel()));
                return;
            }
            if (!plugin.jobs().setLevel(target, job, level)) {
                msg.send(ctx.sender(), "error.not-loaded");
                return;
            }
            msg.send(ctx.sender(), "admin.level-set", Placeholders.create().add("player", target.getName())
                    .parsed("job", job.name()).add("level", level));
            plugin.nexus().audit().record(ctx.sender(), plugin, "job-setlevel", target.getName(), job.id() + " " + level);
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> PlayerArgs.online(plugin, args[0]);
            case 2 -> plugin.catalog().ids();
            default -> List.of();
        }));
        for (String name : List.of("hire", "fire")) {
            boolean hire = name.equals("hire");
            cmd.addSub(SubCommand.of(name).permission("nexusjobs.admin.manage").minArgs(2).executes(ctx -> {
                Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
                Job job = plugin.catalog().get(ctx.arg(1));
                if (target == null) {
                    core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                    return;
                }
                if (job == null) {
                    msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(1)));
                    return;
                }
                JobService.ChangeResult r = hire ? plugin.jobs().join(target, job, true) : plugin.jobs().leave(target, job, true);
                Placeholders ph = Placeholders.create().add("player", target.getName()).parsed("job", job.name());
                switch (r) {
                    case OK -> {
                        msg.send(ctx.sender(), hire ? "admin.hired" : "admin.fired", ph);
                        plugin.nexus().audit().record(ctx.sender(), plugin, "job-" + name, target.getName(), job.id());
                    }
                    case ALREADY -> msg.send(ctx.sender(), "join.already", ph);
                    case NOT_IN -> msg.send(ctx.sender(), "leave.not-in", ph);
                    default -> msg.send(ctx.sender(), "error.not-loaded");
                }
            }).completes((sender, args) -> switch (args.length) {
                case 1 -> PlayerArgs.online(plugin, args[0]);
                case 2 -> plugin.catalog().ids();
                default -> List.of();
            }));
        }
        cmd.addSub(SubCommand.of("reset").permission("nexusjobs.admin.reset").minArgs(1).executes(ctx -> {
            Job job = null;
            if (ctx.size() >= 2) {
                job = plugin.catalog().get(ctx.arg(1));
                if (job == null) {
                    msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(1)));
                    return;
                }
            }
            Job finalJob = job;
            CommandSender sender = ctx.sender();
            PlayerArgs.resolve(plugin, plugin.nexus(), sender, ctx.arg(0), (uuid, name) ->
                    plugin.jobs().reset(uuid, finalJob).whenComplete((v, err) -> {
                        if (err != null) {
                            msg.send(sender, "error.database");
                            return;
                        }
                        Placeholders ph = Placeholders.create().add("player", name);
                        if (finalJob == null) {
                            msg.send(sender, "admin.reset-all", ph);
                        } else {
                            msg.send(sender, "admin.reset-job", ph.parsed("job", finalJob.name()));
                        }
                        plugin.nexus().audit().record(sender, plugin, "job-reset", name,
                                finalJob == null ? "all" : finalJob.id());
                    }));
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> PlayerArgs.online(plugin, args[0]);
            case 2 -> plugin.catalog().ids();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission(JobEditor.PERMISSION).playerOnly().executes(ctx -> {
            if (ctx.size() >= 1) {
                Job job = plugin.catalog().get(ctx.arg(0));
                if (job == null) {
                    msg.send(ctx.sender(), "error.unknown-job", Placeholders.of("job", ctx.arg(0)));
                    return;
                }
                new JobEditorMenu(plugin, job.id()).open(ctx.player());
                return;
            }
            new EditorMenu(plugin, ctx.player()).open(ctx.player());
        }).completes((sender, args) -> args.length == 1 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("import").permission("nexusjobs.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("jobsreborn")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), sub(cmd, "import"));
                return;
            }
            boolean confirm = ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("confirm");
            importJobsReborn(plugin, ctx.sender(), ctx.label(), confirm);
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> List.of("jobsreborn");
            case 2 -> List.of("confirm");
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusjobs.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.catalog().size()));
        }));
    }

    private static void importJobsReborn(NexusJobs plugin, CommandSender sender, String label, boolean confirm) {
        var msg = plugin.messages();
        File folder = new File(plugin.getDataFolder().getParentFile(), "Jobs");
        JobsRebornImporter importer = new JobsRebornImporter(folder, plugin.catalog(),
                plugin.settingsFile().getSection("jobsreborn.job-map"));
        if (!importer.available()) {
            msg.send(sender, "import.none", Placeholders.of("folder", folder.getPath()));
            return;
        }
        importer.scan().whenComplete((scan, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (err != null) {
                Throwable cause = err.getCause() != null ? err.getCause() : err;
                msg.send(sender, "import.failed", Placeholders.of("error", String.valueOf(cause.getMessage())));
                return;
            }
            msg.send(sender, "import.scanning", Placeholders.of("source", scan.source()));
            if (!scan.unknownJobs().isEmpty()) {
                msg.send(sender, "import.unknown", Placeholders.of("jobs", JobsRebornImporter.unknownList(scan.unknownJobs())));
            }
            if (!confirm) {
                msg.send(sender, "import.preview", Placeholders.create().add("rows", scan.rows().size())
                        .add("players", scan.players()).add("label", label));
                return;
            }
            plugin.jobs().saveAll().thenCompose(v -> plugin.jobs().repository().importRows(scan.rows(), System.currentTimeMillis()))
                    .whenComplete((written, err2) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (err2 != null) {
                            msg.send(sender, "import.failed", Placeholders.of("error", String.valueOf(err2.getMessage())));
                            return;
                        }
                        msg.send(sender, "import.done", Placeholders.create().add("written", written)
                                .add("kept", scan.rows().size() - written));
                        plugin.nexus().audit().record(sender, plugin, "job-import", "jobsreborn",
                                written + " rows from " + scan.source());
                        plugin.jobs().reloadOnline();
                        plugin.jobs().refreshBoards();
                    }));
        }));
    }

    private static void info(NexusJobs plugin, CommandSender to, Player target, String label) {
        var msg = plugin.messages();
        JobService s = plugin.jobs();
        PlayerJobs d = s.data(target.getUniqueId());
        if (d == null) {
            msg.send(to, "error.not-loaded");
            return;
        }
        int max = s.maxJobs(target);
        msg.send(to, "info.header", Placeholders.create().add("player", target.getName()).add("count", d.activeCount())
                .add("max", max == Integer.MAX_VALUE ? "∞" : String.valueOf(max)));
        List<Job> active = s.activeJobs(target.getUniqueId());
        if (active.isEmpty()) {
            msg.send(to, "info.none", Placeholders.of("label", label));
        }
        for (Job job : active) {
            PlayerJobs.Entry e = d.get(job.id());
            msg.send(to, "info.line", s.placeholders(job, e.level).add("xp", JobService.format(e.xp))
                    .add("needed", e.level >= job.maxLevel() ? "-" : String.valueOf(job.xpFor(e.level)))
                    .add("percent", s.percent(job, e)));
        }
        double ml = s.limit("money", d);
        double xl = s.limit("xp", d);
        String none = msg.file().getString("menu.no-limit", "no limit");
        msg.send(to, "info.limits", Placeholders.create()
                .add("money_today", plugin.nexus().economy().format(d.moneyToday))
                .add("money_limit", ml < 0 ? none : plugin.nexus().economy().format(ml))
                .add("xp_today", JobService.format(d.xpToday)).add("xp_limit", xl < 0 ? none : JobService.format(xl)));
    }

    private static Double parse(String s) {
        try {
            double v = Double.parseDouble(s);
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static SubCommand sub(NexusCommand cmd, String name) {
        return cmd.subCommands().stream().filter(s -> s.name().equals(name)).findFirst().orElse(null);
    }

    /** For tab completion in the editor help. */
    static List<String> actionTypes() {
        return JobEditorMenu.types();
    }
}
