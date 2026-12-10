package dev.nexus.pluginmanager.command;

import dev.nexus.core.api.NexusModule;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.pluginmanager.NexusPluginManager;
import dev.nexus.pluginmanager.config.BackupException;
import dev.nexus.pluginmanager.config.BackupInfo;
import dev.nexus.pluginmanager.config.BackupManager;
import dev.nexus.pluginmanager.config.ConfigFileInfo;
import dev.nexus.pluginmanager.config.ConfigScanner;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;

/** The /pm sub-commands config, backup and the module-aware reload. */
public final class ConfigCommands {

    private static final int LIST_LIMIT = 30;

    private final NexusPluginManager plugin;

    private ConfigCommands(NexusPluginManager plugin) {
        this.plugin = plugin;
    }

    public static void register(NexusPluginManager plugin, NexusCommand cmd) {
        ConfigCommands c = new ConfigCommands(plugin);
        cmd.addSub(SubCommand.of("config").aliases("configs").permission("pluginmanager.config").minArgs(1)
                .executes(c::config)
                .completes((s, a) -> a.length == 1 ? filter(a[0], plugin.nexus() == null ? List.of() : loadedNames(plugin))
                        : a.length == 2 ? filter(a[1], List.of("list", "validate")) : List.of()));
        cmd.addSub(SubCommand.of("backup").aliases("backups").permission("pluginmanager.backup")
                .executes(c::backup)
                .completes((s, a) -> {
                    if (a.length == 1) {
                        return filter(a[0], List.of("create", "list", "verify", "restore", "delete"));
                    }
                    if (a.length == 2 && a[0].equalsIgnoreCase("create")) {
                        List<String> names = new ArrayList<>(loadedNames(plugin));
                        names.add("nexus");
                        return filter(a[1], names);
                    }
                    if (a.length == 2 && a[0].equalsIgnoreCase("list")) {
                        return filter(a[1], loadedNames(plugin));
                    }
                    if (a.length == 2 && List.of("verify", "restore", "delete").contains(a[0].toLowerCase(Locale.ROOT))) {
                        return filter(a[1], plugin.backups().list(null).stream().map(BackupInfo::id).toList());
                    }
                    return List.of();
                }));
    }

    /** Replaces the reload sub-command of PmCommands with the version that also reloads Nexus plugins. */
    public static void registerReload(NexusPluginManager plugin, NexusCommand cmd) {
        ConfigCommands c = new ConfigCommands(plugin);
        cmd.removeSub("reload");
        cmd.addSub(SubCommand.of("reload").permission("pluginmanager.reload").executes(c::reload)
                .completes((s, a) -> {
                    if (a.length != 1) {
                        return List.of();
                    }
                    List<String> options = new ArrayList<>(List.of("nexus"));
                    plugin.nexus().modules().all().forEach(m -> options.add(m.id()));
                    return filter(a[0], options);
                }));
    }

    // ---- /pm config <plugin> [list|validate] ----

    private void config(CommandContext ctx) {
        Optional<Plugin> found = loaded(ctx.arg(0));
        if (found.isEmpty()) {
            ctx.reply("backup.no-plugin", Placeholders.of("name", ctx.arg(0)));
            return;
        }
        Plugin target = found.get();
        Path root = target.getDataFolder().toPath();
        if (!java.nio.file.Files.isDirectory(root)) {
            ctx.reply("config.no-folder", Placeholders.of("name", target.getName()));
            return;
        }
        ConfigScanner.Result scan = scanner(root);
        if (scan.files().isEmpty()) {
            ctx.reply("config.none", Placeholders.of("name", target.getName()));
            return;
        }
        boolean validate = ctx.arg(1, "list").equalsIgnoreCase("validate");
        if (validate) {
            List<ConfigScanner.YamlProblem> problems = ConfigScanner.validateYaml(root, scan.files());
            long checked = scan.files().stream().filter(f -> f.path().toLowerCase(Locale.ROOT).matches(".*\\.ya?ml")).count();
            ctx.reply("config.validate-header", Placeholders.of("name", target.getName(), "checked", checked, "problems", problems.size()));
            if (problems.isEmpty()) {
                ctx.reply("config.validate-ok");
            }
            problems.forEach(p -> ctx.reply("config.validate-problem", Placeholders.of("path", p.path(), "message", p.message())));
        } else {
            ctx.reply("config.header", Placeholders.of("name", target.getName(), "folder", "plugins/" + root.getFileName()));
            ctx.reply("config.summary", Placeholders.of("count", scan.files().size(), "kb", Math.max(1, scan.totalBytes() / 1024)));
            long now = System.currentTimeMillis();
            List<ConfigFileInfo> files = scan.files();
            for (ConfigFileInfo f : files.subList(0, Math.min(LIST_LIMIT, files.size()))) {
                ctx.reply("config.file", Placeholders.of("path", f.path(), "size", Math.max(1, f.size() / 1024),
                        "ago", plugin.nexus().time().formatSeconds(Math.max(0, (now - f.modified()) / 1000))));
            }
            if (files.size() > LIST_LIMIT) {
                ctx.reply("config.more", Placeholders.of("count", files.size() - LIST_LIMIT));
            }
            if (scan.truncated()) {
                ctx.reply("config.truncated", Placeholders.of("max", plugin.settings().getInt("backups.max-files", 300)));
            }
        }
        for (String error : plugin.nexus().configs().errors(target)) {
            ctx.reply("config.nexus-error", Placeholders.of("message", error));
        }
    }

    private ConfigScanner.Result scanner(Path root) {
        return ConfigScanner.scan(root, plugin.settings().getInt("backups.max-files", 300),
                plugin.settings().getInt("backups.max-file-kb", 2048) * 1024L);
    }

    // ---- /pm backup ----

    private void backup(CommandContext ctx) {
        String action = ctx.arg(0, "").toLowerCase(Locale.ROOT);
        switch (action) {
            case "create" -> create(ctx);
            case "list" -> list(ctx);
            case "verify" -> verify(ctx);
            case "restore" -> restore(ctx);
            case "delete" -> delete(ctx);
            default -> ctx.reply("backup.usage", Placeholders.of("label", ctx.label()));
        }
    }

    private void create(CommandContext ctx) {
        if (ctx.size() < 2) {
            ctx.reply("backup.usage", Placeholders.of("label", ctx.label()));
            return;
        }
        String target = ctx.arg(1);
        String note = ctx.size() > 2 ? ctx.joined(2) : "";
        if (target.equalsIgnoreCase("nexus")) {
            List<Plugin> nexus = java.util.Arrays.stream(plugin.getServer().getPluginManager().getPlugins())
                    .filter(p -> p.getPluginMeta().getMainClass() != null && p.getPluginMeta().getMainClass().startsWith("dev.nexus.")).toList();
            List<String[]> jobs = nexus.stream().map(p -> new String[]{p.getName(), p.getPluginMeta().getVersion(),
                    p.getDataFolder().toPath().toString()}).toList();
            ctx.reply("backup.working");
            async(ctx, () -> {
                List<String> skipped = new ArrayList<>();
                int ok = 0;
                for (String[] job : jobs) {
                    try {
                        plugin.backups().create(job[0], job[1], Path.of(job[2]), note);
                        ok++;
                    } catch (BackupException e) {
                        skipped.add(job[0]);
                    }
                }
                return new Object[]{ok, skipped};
            }, result -> {
                @SuppressWarnings("unchecked")
                List<String> skipped = (List<String>) result[1];
                plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.backup.create", "nexus", result[0] + " backed up");
                ctx.reply("backup.created-many", Placeholders.of("ok", result[0], "skipped", skipped.size(),
                        "list", skipped.isEmpty() ? "-" : String.join(", ", skipped)));
            });
            return;
        }
        Optional<Plugin> found = loaded(target);
        if (found.isEmpty()) {
            ctx.reply("backup.no-plugin", Placeholders.of("name", target));
            return;
        }
        Plugin p = found.get();
        Path data = p.getDataFolder().toPath();
        ctx.reply("backup.working");
        async(ctx, () -> plugin.backups().create(p.getName(), p.getPluginMeta().getVersion(), data, note), info -> {
            plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.backup.create", p.getName(), info.id());
            ctx.reply("backup.created", Placeholders.of("id", info.id(), "files", info.fileCount(), "kb", Math.max(1, info.zipBytes() / 1024)));
        });
    }

    private void list(CommandContext ctx) {
        String filterName = ctx.arg(1, "");
        String filter = filterName.isEmpty() ? null : loaded(filterName).map(Plugin::getName).orElse(filterName);
        async(ctx, () -> plugin.backups().list(filter), backups -> {
            String label = filter == null ? "" : " of " + filter;
            if (backups.isEmpty()) {
                ctx.reply("backup.none", Placeholders.of("filter", label));
                return;
            }
            ctx.reply("backup.list-header", Placeholders.of("filter", label, "count", backups.size()));
            long now = System.currentTimeMillis();
            for (BackupInfo b : backups.subList(0, Math.min(LIST_LIMIT, backups.size()))) {
                ctx.reply("backup.list-line", Placeholders.create().add("id", b.id()).add("plugin", b.plugin())
                        .add("version", b.pluginVersion()).add("files", b.fileCount()).add("kb", Math.max(1, b.zipBytes() / 1024))
                        .add("ago", plugin.nexus().time().formatSeconds(Math.max(0, (now - b.created()) / 1000)))
                        .add("note", b.note().isEmpty() ? "" : " - " + b.note()));
            }
            if (backups.size() > LIST_LIMIT) {
                ctx.reply("backup.list-more", Placeholders.of("count", backups.size() - LIST_LIMIT));
            }
        });
    }

    private void verify(CommandContext ctx) {
        String id = ctx.arg(1, "");
        async(ctx, () -> plugin.backups().verify(id), result -> {
            if (result.ok()) {
                ctx.reply("backup.verify-ok", Placeholders.of("id", id, "files", result.files()));
                return;
            }
            ctx.reply("backup.verify-bad", Placeholders.of("id", id));
            result.problems().stream().limit(10).forEach(p -> ctx.reply("backup.verify-problem", Placeholders.of("problem", p)));
        });
    }

    private void restore(CommandContext ctx) {
        if (!plugin.nexus().permissions().has(ctx.sender(), "pluginmanager.backup.restore")) {
            ctx.coreMessages().send(ctx.sender(), "general.no-permission");
            return;
        }
        String id = ctx.arg(1, "");
        boolean confirm = ctx.arg(2, "").equalsIgnoreCase("confirm");
        Optional<BackupInfo> info = plugin.backups().find(id);
        if (info.isEmpty()) {
            ctx.reply("backup.failed", Placeholders.of("message", "no backup called " + id));
            return;
        }
        Optional<Plugin> target = loaded(info.get().plugin());
        if (target.isEmpty()) {
            ctx.reply("backup.restore-not-loaded", Placeholders.of("plugin", info.get().plugin()));
            return;
        }
        Plugin p = target.get();
        boolean nexus = p.getPluginMeta().getMainClass() != null && p.getPluginMeta().getMainClass().startsWith("dev.nexus.");
        Path data = p.getDataFolder().toPath();
        String version = p.getPluginMeta().getVersion();
        if (!confirm) {
            async(ctx, () -> plugin.backups().plan(id, data), plan -> {
                long fresh = plan.count(BackupManager.Status.NEW);
                long changed = plan.count(BackupManager.Status.CHANGED);
                if (fresh + changed == 0) {
                    ctx.reply("backup.restore-nothing");
                    return;
                }
                ctx.reply("backup.restore-plan", Placeholders.create().add("id", id).add("plugin", p.getName())
                        .add("new", fresh).add("changed", changed).add("same", plan.count(BackupManager.Status.SAME)));
                if (!nexus) {
                    ctx.reply("backup.restore-warning-third", Placeholders.of("plugin", p.getName()));
                }
                ctx.reply("backup.restore-confirm", Placeholders.of("label", ctx.label(), "id", id));
            });
            return;
        }
        ctx.reply("backup.working");
        async(ctx, () -> plugin.backups().restore(id, data, version), result -> {
            plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.backup.restore", p.getName() + " from " + id,
                    result.written() + " written");
            if (result.written() == 0) {
                ctx.reply("backup.restore-nothing");
                return;
            }
            ctx.reply(result.preRestoreBackup().isEmpty() ? "backup.restore-done-nopre" : "backup.restore-done",
                    Placeholders.of("written", result.written(), "id", id, "pre", result.preRestoreBackup()));
            if (nexus) {
                ctx.reply("backup.restore-next-nexus", Placeholders.of("label", ctx.label(), "module", moduleOf(p).orElse("<module>")));
            } else {
                ctx.reply("backup.restore-next-third", Placeholders.of("plugin", p.getName()));
            }
        });
    }

    private void delete(CommandContext ctx) {
        if (!plugin.nexus().permissions().has(ctx.sender(), "pluginmanager.backup.delete")) {
            ctx.coreMessages().send(ctx.sender(), "general.no-permission");
            return;
        }
        String id = ctx.arg(1, "");
        if (plugin.backups().find(id).isEmpty()) {
            ctx.reply("backup.failed", Placeholders.of("message", "no backup called " + id));
            return;
        }
        if (!ctx.arg(2, "").equalsIgnoreCase("confirm")) {
            ctx.reply("backup.delete-confirm", Placeholders.of("id", id, "label", ctx.label()));
            return;
        }
        async(ctx, () -> {
            plugin.backups().delete(id);
            return id;
        }, done -> {
            plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.backup.delete", id, "");
            ctx.reply("backup.deleted", Placeholders.of("id", id));
        });
    }

    // ---- /pm reload [nexus|<plugin>] ----

    private void reload(CommandContext ctx) {
        String target = ctx.arg(0, "");
        if (target.isEmpty()) {
            plugin.reload();
            plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.reload", plugin.getName(), "");
            ctx.reply("reloaded");
            return;
        }
        if (target.equalsIgnoreCase("nexus")) {
            List<String> failed = plugin.nexus().modules().reloadAll();
            List<String> all = plugin.nexus().modules().all().stream().map(NexusModule::id).filter(id -> !failed.contains(id)).sorted().toList();
            plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.reload", "nexus",
                    all.size() + " reloaded, " + failed.size() + " failed");
            ctx.reply("reload.nexus-done", Placeholders.of("list", String.join(", ", all)));
            failed.forEach(id -> ctx.reply("reload.module-failed", Placeholders.of("module", id)));
            return;
        }
        Optional<NexusModule> module = plugin.nexus().modules().all().stream()
                .filter(m -> m.id().equalsIgnoreCase(target) || m.plugin().getName().equalsIgnoreCase(target)).findFirst();
        if (module.isPresent()) {
            boolean ok = plugin.nexus().modules().reload(module.get());
            plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.reload", module.get().plugin().getName(), ok ? "ok" : "failed");
            ctx.reply(ok ? "reload.module-done" : "reload.module-failed", Placeholders.of("module", module.get().plugin().getName()));
            return;
        }
        Optional<Plugin> other = loaded(target);
        if (other.isEmpty()) {
            ctx.reply("no-such-plugin", Placeholders.of("name", target));
        } else if (other.get().getPluginMeta().getMainClass() != null && other.get().getPluginMeta().getMainClass().startsWith("dev.nexus.")) {
            ctx.reply("reload.not-module", Placeholders.of("name", other.get().getName()));
        } else {
            ctx.reply("reload.third-party", Placeholders.of("name", other.get().getName()));
        }
    }

    // ---- helpers ----

    private Optional<String> moduleOf(Plugin p) {
        return plugin.nexus().modules().all().stream().filter(m -> m.plugin() == p).map(NexusModule::id).findFirst();
    }

    private Optional<Plugin> loaded(String name) {
        for (Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            if (p.getName().equalsIgnoreCase(name)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    private static List<String> loadedNames(NexusPluginManager plugin) {
        return java.util.Arrays.stream(plugin.getServer().getPluginManager().getPlugins()).map(Plugin::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private static List<String> filter(String prefix, List<String> options) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(p)).toList();
    }

    /** Runs file work off the main thread, then reports on the main thread; a failure is shown as a backup problem. */
    private <T> void async(CommandContext ctx, ThrowingSupplier<T> work, Consumer<T> done) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            T result;
            String error = null;
            try {
                result = work.get();
            } catch (BackupException e) {
                result = null;
                error = e.getMessage();
            } catch (RuntimeException e) {
                result = null;
                error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            }
            T finalResult = result;
            String finalError = error;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (finalError != null) {
                    ctx.reply("backup.failed", Placeholders.of("message", finalError));
                } else {
                    done.accept(finalResult);
                }
            });
        });
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws BackupException;
    }
}
