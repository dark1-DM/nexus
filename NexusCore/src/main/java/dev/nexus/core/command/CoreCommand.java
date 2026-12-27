package dev.nexus.core.command;

import dev.nexus.core.NexusCore;
import dev.nexus.core.api.NexusModule;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Builds NexusCore's {@code /nexus} command. Other Nexus plugins add sub-commands to it through
 * {@link NexusCore#coreCommand()} (NexusMenus adds {@code /nexus menu}). Without arguments it runs the {@code menu}
 * sub-command when one is installed and the sender may use it; otherwise it shows the help list.
 */
public final class CoreCommand {

    private CoreCommand() {
    }

    public static NexusCommand create(NexusCore core) {
        NexusCommand command = core.commands().create(core, core.coreConfig(), "nexus", "nexus",
                List.of("nexuscore", "ncore"), null, core.coreMessages());
        if (command == null) {
            return null;
        }
        MessageBundle msg = core.coreMessages();
        command.defaultAction(ctx -> {
            var menu = command.sub("menu");
            if (ctx.isPlayer() && menu.isPresent()
                    && (menu.get().permission() == null || core.permissions().has(ctx.sender(), menu.get().permission()))) {
                command.execute(ctx.sender(), ctx.label(), new String[]{"menu"});
            } else {
                command.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        command.addSub(SubCommand.of("info").permission("nexus.command.info").executes(ctx -> {
            msg.send(ctx.sender(), "command.info.header", Placeholders.of("version", core.version()));
            msg.send(ctx.sender(), "command.info.database", Placeholders.of("type", core.database().type().name()));
            msg.send(ctx.sender(), "command.info.economy", Placeholders.of("provider", core.economy().providerName()));
            msg.send(ctx.sender(), "command.info.modules", Placeholders.of("count", core.modules().all().size()));
            var versions = core.versions();
            msg.send(ctx.sender(), "command.info.environment", Placeholders.of("minecraft", versions.minecraftVersion(),
                    "java", versions.javaVersion()).add("api", versions.apiVersion()));
            if (!versions.isSupportedMinecraft() || versions.javaVersion() < dev.nexus.core.version.VersionService.REQUIRED_JAVA) {
                msg.send(ctx.sender(), "command.info.environment-warning");
            }
            Map<String, Boolean> status = core.integrations().status();
            long active = status.values().stream().filter(Boolean::booleanValue).count();
            msg.send(ctx.sender(), "command.info.integrations", Placeholders.of("active", active, "total", status.size())
                    .add("label", ctx.label()));
            for (Map.Entry<String, Boolean> entry : status.entrySet()) {
                if (entry.getValue()) {
                    msg.send(ctx.sender(), "command.info.integration-on", Placeholders.of("name", entry.getKey()));
                }
            }
        }));
        command.addSub(SubCommand.of("integrations").aliases("hooks").permission("nexus.command.integrations").executes(ctx -> {
            var details = core.integrations().details();
            long active = details.stream().filter(dev.nexus.core.integration.IntegrationInfo::active).count();
            msg.send(ctx.sender(), "command.integrations.header", Placeholders.of("active", active, "total", details.size()));
            boolean all = ctx.size() >= 1 && ctx.arg(0).equalsIgnoreCase("all");
            List<String> missing = new ArrayList<>();
            for (var info : details) {
                Placeholders ph = Placeholders.of("name", info.name(), "version", info.version())
                        .add("min", info.minVersion()).add("purpose", info.purpose());
                switch (info.state()) {
                    case ACTIVE -> msg.send(ctx.sender(), "command.integrations.active", ph);
                    case DISABLED -> msg.send(ctx.sender(), "command.integrations.disabled", ph);
                    case OUTDATED -> msg.send(ctx.sender(), "command.integrations.outdated", ph);
                    case MISSING -> {
                        if (all) {
                            msg.send(ctx.sender(), "command.integrations.missing", ph);
                        } else {
                            missing.add(info.name());
                        }
                    }
                }
            }
            if (!missing.isEmpty()) {
                msg.send(ctx.sender(), "command.integrations.missing-summary", Placeholders.of("names", String.join(", ", missing)));
            }
        }).completes((sender, args) -> args.length == 1 ? List.of("all") : List.of()));
        command.addSub(SubCommand.of("log").aliases("audit").permission("nexus.command.log").executes(ctx -> {
            String filter = null;
            int count = 10;
            for (int i = 0; i < ctx.size(); i++) {
                String a = ctx.arg(i);
                if (a.matches("\\d{1,3}")) {
                    count = Integer.parseInt(a);
                } else if (a.matches("[A-Za-z0-9_.]{1,32}")) {
                    filter = a;
                }
            }
            int limit = Math.max(1, Math.min(50, count));
            SimpleDateFormat fmt = new SimpleDateFormat(core.coreConfig().getString("formats.date-time", "yyyy-MM-dd HH:mm"), Locale.ROOT);
            core.audit().recent(limit, filter).whenComplete((entries, error) -> core.getServer().getScheduler().runTask(core, () -> {
                if (error != null) {
                    msg.send(ctx.sender(), "command.log.failed");
                    return;
                }
                if (entries.isEmpty()) {
                    msg.send(ctx.sender(), "command.log.empty");
                    return;
                }
                msg.send(ctx.sender(), "command.log.header", Placeholders.of("count", entries.size()));
                for (var e : entries) {
                    msg.send(ctx.sender(), "command.log.entry", Placeholders.create()
                            .add("time", fmt.format(new Date(e.time())))
                            .add("actor", e.actorName()).add("plugin", e.plugin()).add("action", e.action())
                            .add("target", e.target()).add("details", e.details()));
                }
            }));
        }).completes((sender, args) -> args.length == 1
                ? core.getServer().getOnlinePlayers().stream().map(Player::getName).toList() : List.of()));
        command.addSub(SubCommand.of("modules").permission("nexus.command.modules").executes(ctx -> {
            var menu = command.sub("menu");
            if (ctx.isPlayer() && ctx.size() == 0 && menu.isPresent()
                    && (menu.get().permission() == null || core.permissions().has(ctx.sender(), menu.get().permission()))) {
                command.execute(ctx.sender(), ctx.label(), new String[]{"menu", "modules"});
                return;
            }
            var all = core.modules().all();
            msg.send(ctx.sender(), "command.modules.header", Placeholders.of("count", all.size()));
            if (all.isEmpty()) {
                msg.send(ctx.sender(), "command.modules.none");
            }
            for (NexusModule module : all) {
                msg.send(ctx.sender(), "command.modules.entry",
                        Placeholders.of("name", module.name(), "id", module.id(), "version", module.version()));
            }
        }).completes((sender, args) -> args.length == 1 ? List.of("list") : List.of()));
        command.addSub(SubCommand.of("reload").permission("nexus.command.reload").executes(ctx -> {
            if (ctx.size() >= 1 && !ctx.arg(0).equalsIgnoreCase("all")) {
                Optional<NexusModule> module = core.modules().get(ctx.arg(0));
                if (module.isEmpty()) {
                    msg.send(ctx.sender(), "command.reload.unknown-module", Placeholders.of("module", ctx.arg(0)));
                    return;
                }
                long start = System.nanoTime();
                boolean ok = core.modules().reload(module.get());
                List<String> broken = core.configs().errors(module.get().plugin());
                if (ok && !broken.isEmpty()) {
                    msg.send(ctx.sender(), "command.reload.module-config-errors", Placeholders.of("module", module.get().name(),
                            "files", String.join(", ", broken)));
                    return;
                }
                msg.send(ctx.sender(), ok ? "command.reload.module-success" : "command.reload.module-failed",
                        Placeholders.of("module", module.get().name(), "ms", (System.nanoTime() - start) / 1_000_000));
                return;
            }
            long start = System.nanoTime();
            List<String> failed = core.reloadEverything();
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (failed.isEmpty()) {
                msg.send(ctx.sender(), "command.reload.success", Placeholders.of("ms", ms));
            } else {
                msg.send(ctx.sender(), "command.reload.partial", Placeholders.of("ms", ms, "failed", String.join(", ", failed)));
            }
        }).completes((sender, args) -> {
            List<String> out = new ArrayList<>();
            if (args.length == 1) {
                out.add("all");
                core.modules().all().forEach(m -> out.add(m.id()));
            }
            return out;
        }));
        command.addSub(SubCommand.of("player").permission("nexus.command.player").minArgs(1).executes(ctx -> {
            String name = ctx.arg(0);
            if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
                msg.send(ctx.sender(), "general.player-not-found", Placeholders.of("player", name));
                return;
            }
            core.players().lookup(name).thenAccept(result -> core.getServer().getScheduler().runTask(core, () -> {
                if (result.isEmpty()) {
                    msg.send(ctx.sender(), "general.player-not-found", Placeholders.of("player", name));
                    return;
                }
                var record = result.get();
                long playtime = core.players().get(record.uuid()).map(p -> p.playtimeSeconds()).orElse(record.playtimeSeconds());
                boolean online = core.getServer().getPlayer(record.uuid()) != null;
                SimpleDateFormat fmt = new SimpleDateFormat(core.coreConfig().getString("formats.date-time", "yyyy-MM-dd HH:mm"), Locale.ROOT);
                msg.send(ctx.sender(), "command.player.info", Placeholders.create()
                        .add("player", record.name())
                        .add("uuid", record.uuid())
                        .add("first_join", fmt.format(new Date(record.firstJoin())))
                        .add("last_seen", online ? msg.file().getString("command.player.online-now", "online") : fmt.format(new Date(record.lastSeen())))
                        .add("playtime", core.time().formatSeconds(playtime))
                        .add("platform", record.bedrock() ? "Bedrock" : "Java"));
            }));
        }).completes((sender, args) -> args.length == 1
                ? core.getServer().getOnlinePlayers().stream().map(Player::getName).toList() : List.of()));
        command.addSub(SubCommand.of("backup").permission("nexus.command.backup").executes(ctx -> {
            var backups = core.backups();
            if (ctx.size() >= 1 && ctx.arg(0).equalsIgnoreCase("list")) {
                List<java.io.File> files = backups.list();
                msg.send(ctx.sender(), "command.backup.list-header", Placeholders.of("count", files.size(),
                        "folder", "plugins/NexusCore/backups"));
                for (java.io.File f : files) {
                    msg.send(ctx.sender(), "command.backup.list-entry", Placeholders.of("file", f.getName(),
                            "size", formatSize(f.length())));
                }
                return;
            }
            msg.send(ctx.sender(), "command.backup.started");
            backups.backupAsync("manual").whenComplete((file, error) -> core.getServer().getScheduler().runTask(core, () -> {
                if (error != null) {
                    msg.send(ctx.sender(), "command.backup.failed");
                    return;
                }
                msg.send(ctx.sender(), "command.backup.done", Placeholders.of("file", file.getName(),
                        "size", formatSize(file.length())));
                core.audit().record(ctx.sender(), core, "database.backup", file.getName(), "");
            }));
        }).completes((sender, args) -> args.length == 1 ? List.of("now", "list") : List.of()));
        command.addSub(SubCommand.of("storage").permission("nexus.command.storage").executes(ctx -> {
            if (ctx.size() < 2 || !ctx.arg(0).equalsIgnoreCase("import")) {
                msg.send(ctx.sender(), "command.storage.help", Placeholders.of("label", ctx.label(),
                        "type", core.database().type().name()));
                return;
            }
            java.io.File folder = core.getDataFolder().getAbsoluteFile();
            java.io.File file = new java.io.File(folder, ctx.arg(1)).getAbsoluteFile();
            if (!file.toPath().normalize().startsWith(folder.toPath().normalize()) || !file.isFile()) {
                msg.send(ctx.sender(), "command.storage.no-file", Placeholders.of("file", ctx.arg(1)));
                return;
            }
            if (!core.getServer().getOnlinePlayers().isEmpty()) {
                msg.send(ctx.sender(), "command.storage.players-online");
                return;
            }
            if (ctx.size() < 3 || !ctx.arg(2).equalsIgnoreCase("confirm")) {
                msg.send(ctx.sender(), "command.storage.confirm", Placeholders.of("label", ctx.label(), "file", ctx.arg(1)));
                return;
            }
            msg.send(ctx.sender(), "command.storage.started");
            new dev.nexus.core.database.StorageMigrator(core.database(), core.backups(), core.logger()).importSqlite(file)
                    .whenComplete((result, error) -> core.getServer().getScheduler().runTask(core, () -> {
                        if (error != null) {
                            Throwable cause = error.getCause() != null ? error.getCause() : error;
                            msg.send(ctx.sender(), "command.storage.failed", Placeholders.of("error", String.valueOf(cause.getMessage())));
                            return;
                        }
                        msg.send(ctx.sender(), "command.storage.done", Placeholders.of("rows", result.totalRows(),
                                "tables", result.copied().size(), "backup", result.backup().getName()));
                        result.skipped().forEach((table, why) -> msg.send(ctx.sender(), "command.storage.skipped",
                                Placeholders.of("table", table, "reason", why)));
                        core.audit().record(ctx.sender(), core, "database.import", file.getName(),
                                result.totalRows() + " rows");
                    }));
        }).completes((sender, args) -> args.length == 1 ? List.of("import") : List.of()));
        command.addSub(SubCommand.of("health").aliases("status").permission("nexus.command.health")
                .executes(ctx -> health(core, ctx)));
        command.addSub(SubCommand.of("validate").aliases("check").permission("nexus.command.validate").executes(ctx -> {
            var files = core.configs().all();
            var issues = dev.nexus.core.config.ConfigValidator.validate(files);
            long plugins = files.stream().map(f -> f.plugin().getName()).distinct().count();
            if (issues.isEmpty()) {
                msg.send(ctx.sender(), "command.validate.ok", Placeholders.of("files", files.size(), "plugins", plugins));
                return;
            }
            long errors = issues.stream().filter(i -> i.level() == dev.nexus.core.config.ConfigValidator.Level.ERROR).count();
            msg.send(ctx.sender(), "command.validate.header", Placeholders.of("files", files.size(), "errors", errors)
                    .add("warnings", issues.size() - errors));
            int shown = 0;
            for (var issue : issues) {
                if (shown++ == 15) {
                    msg.send(ctx.sender(), "command.validate.more", Placeholders.of("count", issues.size() - 15, "label", ctx.label()));
                    break;
                }
                msg.send(ctx.sender(), issue.level() == dev.nexus.core.config.ConfigValidator.Level.ERROR
                        ? "command.validate.error" : "command.validate.warning", Placeholders.of("plugin", issue.plugin(),
                        "file", issue.file()).add("path", issue.path()).add("message", issue.message()));
            }
        }));
        command.addSub(SubCommand.of("diagnostics").aliases("report", "dump").permission("nexus.command.diagnostics").executes(ctx -> {
            msg.send(ctx.sender(), "command.diagnostics.started");
            dev.nexus.core.util.DiagnosticsReport.write(core).whenComplete((file, error) -> core.getServer().getScheduler().runTask(core, () -> {
                if (error != null) {
                    Throwable cause = error.getCause() != null ? error.getCause() : error;
                    core.nexusLogger().warn("Diagnostics report failed: " + cause);
                    msg.send(ctx.sender(), "command.diagnostics.failed", Placeholders.of("error", String.valueOf(cause.getMessage())));
                    return;
                }
                msg.send(ctx.sender(), "command.diagnostics.done", Placeholders.of("file", file.getName()));
            }));
        }));
        command.addSub(SubCommand.of("debug").permission("nexus.command.debug").executes(ctx -> {
            boolean hasModule = ctx.size() >= 1 && !isSwitch(ctx.arg(0));
            if (hasModule) {
                var plugin = core.getServer().getPluginManager().getPlugin(ctx.arg(0));
                if (plugin == null) {
                    msg.send(ctx.sender(), "command.debug.unknown-module", Placeholders.of("module", ctx.arg(0)));
                    return;
                }
                boolean value = ctx.size() >= 2 ? isOn(ctx.arg(1)) : !core.isModuleDebug(plugin.getName());
                core.setModuleDebug(plugin.getName(), value);
                msg.send(ctx.sender(), value ? "command.debug.module-enabled" : "command.debug.module-disabled",
                        Placeholders.of("module", plugin.getName()));
                return;
            }
            boolean value = ctx.size() >= 1 ? isOn(ctx.arg(0)) : !core.nexusLogger().isDebug();
            core.nexusLogger().setDebug(value);
            msg.send(ctx.sender(), value ? "command.debug.enabled" : "command.debug.disabled");
        }).completes((sender, args) -> {
            if (args.length == 1) {
                List<String> out = new ArrayList<>(List.of("on", "off"));
                for (var p : core.getServer().getPluginManager().getPlugins()) {
                    if (p.getName().startsWith("Nexus")) {
                        out.add(p.getName());
                    }
                }
                return out;
            }
            return args.length == 2 && !isSwitch(args[0]) ? List.of("on", "off") : List.of();
        }));
        return command;
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }

    private static boolean isSwitch(String arg) {
        String a = arg.toLowerCase(Locale.ROOT);
        return a.equals("on") || a.equals("off") || a.equals("true") || a.equals("false");
    }

    private static boolean isOn(String arg) {
        return arg.equalsIgnoreCase("on") || arg.equalsIgnoreCase("true");
    }

    /** One screen an owner can read at a glance: speed, memory, worlds, database and config files. */
    private static void health(NexusCore core, CommandContext ctx) {
        MessageBundle msg = core.coreMessages();
        var server = core.getServer();
        msg.send(ctx.sender(), "command.health.header");
        msg.send(ctx.sender(), "command.health.tps", Placeholders.of("tps", safe(() -> {
            double[] tps = server.getTPS();
            return String.format(Locale.ROOT, "%.1f, %.1f, %.1f", tps[0], tps[1], tps[2]);
        }), "mspt", safe(() -> String.format(Locale.ROOT, "%.1f", server.getAverageTickTime()))));
        Runtime runtime = Runtime.getRuntime();
        long mb = 1024 * 1024;
        msg.send(ctx.sender(), "command.health.memory",
                Placeholders.of("used", (runtime.totalMemory() - runtime.freeMemory()) / mb, "max", runtime.maxMemory() / mb));
        for (var world : server.getWorlds()) {
            msg.send(ctx.sender(), "command.health.world", Placeholders.of("world", world.getName(),
                    "chunks", safe(() -> String.valueOf(world.getLoadedChunks().length)),
                    "entities", safe(() -> String.valueOf(world.getEntityCount()))).add("players", world.getPlayers().size()));
        }
        var issues = dev.nexus.core.config.ConfigValidator.validate(core.configs().all());
        if (issues.isEmpty()) {
            msg.send(ctx.sender(), "command.health.config-ok");
        } else {
            msg.send(ctx.sender(), "command.health.config-problems",
                    Placeholders.of("count", issues.size(), "label", ctx.label()));
        }
        long start = System.nanoTime();
        core.database().schemaVersionsAsync().whenComplete((versions, error) -> {
            long ping = (System.nanoTime() - start) / 1_000_000;
            server.getScheduler().runTask(core, () -> msg.send(ctx.sender(), "command.health.database",
                    Placeholders.of("ping", error == null ? ping + " ms" : "not reachable")));
        });
    }

    /** A value the server can't provide doesn't stop the rest. */
    private static String safe(java.util.function.Supplier<String> value) {
        try {
            return value.get();
        } catch (RuntimeException | LinkageError e) {
            return "n/a";
        }
    }
}
