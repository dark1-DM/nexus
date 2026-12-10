package dev.nexus.pluginmanager.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.pluginmanager.DependencyIssue;
import dev.nexus.pluginmanager.NexusPluginManager;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.ServerSnapshot;
import dev.nexus.pluginmanager.errors.Attribution;
import dev.nexus.pluginmanager.errors.ErrorGroup;
import dev.nexus.pluginmanager.errors.ErrorMonitor;
import dev.nexus.pluginmanager.integration.ConflictDetector;
import dev.nexus.pluginmanager.perf.ServerMetrics;
import dev.nexus.pluginmanager.integration.Finding;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.KnownPlugin;
import dev.nexus.pluginmanager.integration.SupportLevel;
import dev.nexus.pluginmanager.scan.DependencyAnalyzer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/** The read-only /pm sub-commands: summary, plugins, info, dependencies, integrations, errors and performance. */
public final class PmCommands {

    private static final List<String> FILTERS = List.of("nexus", "thirdparty", "problems", "disabled");

    private final NexusPluginManager plugin;

    private PmCommands(NexusPluginManager plugin) {
        this.plugin = plugin;
    }

    public static void register(NexusPluginManager plugin, NexusCommand cmd) {
        PmCommands commands = new PmCommands(plugin);
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer() && plugin.settings().getBoolean("gui.open-on-command", true)
                    && plugin.nexus().permissions().has(ctx.sender(), "pluginmanager.use")) {
                plugin.gui().open(ctx.player(), "main", null);
            } else {
                commands.summary(ctx);
            }
        });
        cmd.addSub(SubCommand.of("gui").aliases("menu").permission("pluginmanager.use").playerOnly()
                .executes(ctx -> {
                    String id = ctx.arg(0, "main").toLowerCase(java.util.Locale.ROOT);
                    String arg = ctx.size() > 1 ? ctx.arg(1) : null;
                    if (id.equals("info")) {
                        id = "plugin";
                    }
                    if (!plugin.gui().open(ctx.player(), id, arg)) {
                        if (!java.util.Set.of("plugin").contains(id) && !dev.nexus.pluginmanager.gui.PmGui.MENU_PERMISSIONS.containsKey(id)) {
                            ctx.reply("gui-unknown", Placeholders.of("list", String.join(", ", new java.util.TreeSet<>(
                                    dev.nexus.pluginmanager.gui.PmGui.MENU_PERMISSIONS.keySet()))));
                        }
                    }
                })
                .completes((s, a) -> a.length == 1 ? filter(a[0], new ArrayList<>(dev.nexus.pluginmanager.gui.PmGui.MENU_PERMISSIONS.keySet()))
                        : a.length == 2 ? filter(a[1], names(plugin.snapshot())) : List.of()));
        cmd.addSub(SubCommand.of("plugins").aliases("list").permission("pluginmanager.plugins")
                .executes(commands::plugins)
                .completes((s, a) -> a.length == 1 ? filter(a[0], FILTERS) : List.of()));
        cmd.addSub(SubCommand.of("info").permission("pluginmanager.info").minArgs(1)
                .executes(commands::info)
                .completes((s, a) -> a.length == 1 ? filter(a[0], names(plugin.snapshot())) : List.of()));
        cmd.addSub(SubCommand.of("dependencies").aliases("deps").permission("pluginmanager.dependencies")
                .executes(commands::dependencies)
                .completes((s, a) -> {
                    if (a.length != 1) {
                        return List.of();
                    }
                    List<String> options = new ArrayList<>(names(plugin.snapshot()));
                    options.add("notes");
                    return filter(a[0], options);
                }));
        cmd.addSub(SubCommand.of("integrations").aliases("integration").permission("pluginmanager.integrations")
                .executes(commands::integrations)
                .completes((s, a) -> a.length == 1 ? filter(a[0], plugin.integrations().known().stream()
                        .map(KnownPlugin::id).toList()) : List.of()));
        cmd.addSub(SubCommand.of("errors").aliases("error").permission("pluginmanager.errors")
                .executes(commands::errors)
                .completes((s, a) -> {
                    if (a.length == 1) {
                        List<String> options = new ArrayList<>(names(plugin.snapshot()));
                        options.addAll(List.of("show", "clear"));
                        return filter(a[0], options);
                    }
                    return a.length == 2 && a[0].equalsIgnoreCase("clear") ? filter(a[1], names(plugin.snapshot())) : List.of();
                }));
        cmd.addSub(SubCommand.of("performance").aliases("perf").permission("pluginmanager.performance")
                .executes(commands::performance));
        ConfigCommands.register(plugin, cmd);
        ConfigCommands.registerReload(plugin, cmd);
    }

    // ---- /pm ----

    private void summary(CommandContext ctx) {
        ServerSnapshot snapshot = plugin.snapshot();
        long enabled = snapshot.plugins().stream().filter(PluginInfo::enabled).count();
        long nexus = snapshot.plugins().stream().filter(PluginInfo::nexus).count();
        long problems = DependencyAnalyzer.analyze(snapshot).stream().filter(i -> i.type().problem()).count();
        ctx.reply("summary.header");
        ctx.reply("summary.plugins", Placeholders.create().add("total", snapshot.plugins().size())
                .add("enabled", enabled).add("disabled", snapshot.plugins().size() - enabled)
                .add("nexus", nexus).add("third", snapshot.plugins().size() - nexus));
        if (problems > 0) {
            ctx.reply("summary.problems", Placeholders.create().add("problems", problems).add("label", ctx.label()));
        } else {
            ctx.reply("summary.clean");
        }
        ctx.reply("summary.hint", Placeholders.create().add("label", ctx.label()).add("plugin", "<plugin>"));
    }

    // ---- /pm plugins [filter] [page] ----

    private void plugins(CommandContext ctx) {
        String[] args = ctx.args();
        int page = 1;
        String filter = "";
        if (args.length >= 1 && args[args.length - 1].matches("\\d{1,6}")) {
            page = Math.max(1, Integer.parseInt(args[args.length - 1]));
            args = java.util.Arrays.copyOf(args, args.length - 1);
        }
        if (args.length >= 1) {
            filter = args[0];
        }
        ServerSnapshot snapshot = plugin.snapshot();
        List<DependencyIssue> issues = DependencyAnalyzer.analyze(snapshot).stream()
                .filter(i -> i.type().problem()).toList();
        Predicate<PluginInfo> predicate = predicate(filter, issues);
        List<PluginInfo> matching = snapshot.plugins().stream().filter(predicate)
                .sorted(Comparator.comparing(PluginInfo::name, String.CASE_INSENSITIVE_ORDER)).toList();
        if (matching.isEmpty()) {
            ctx.reply("plugins.empty", Placeholders.of("filter", filter.isEmpty() ? "*" : filter));
            ctx.reply("plugins.filters");
            return;
        }
        int pageSize = Math.max(1, plugin.settings().getInt("display.page-size", 12));
        int pages = (matching.size() + pageSize - 1) / pageSize;
        page = Math.min(page, pages);
        List<PluginInfo> shown = matching.subList((page - 1) * pageSize, Math.min(matching.size(), page * pageSize));
        ctx.reply("plugins.header", Placeholders.create().add("shown", matching.size())
                .add("total", snapshot.plugins().size()).add("page", page).add("pages", pages));
        for (PluginInfo info : shown) {
            long count = issues.stream().filter(i -> i.plugin().equalsIgnoreCase(info.name())).count();
            Placeholders ph = Placeholders.create().add("name", info.name()).add("version", info.version())
                    .parsed("state", text(info.enabled() ? "state-enabled" : "state-disabled"))
                    .parsed("source", text(info.nexus() ? "source-nexus" : "source-third"))
                    .parsed("problems", count == 0 ? "" : plugin.messages().text("plugins.problems", "",
                            null).replace("<count>", String.valueOf(count)));
            ctx.reply("plugins.line", ph);
        }
    }

    private static Predicate<PluginInfo> predicate(String filter, List<DependencyIssue> issues) {
        String f = filter.toLowerCase(Locale.ROOT);
        return switch (f) {
            case "" -> p -> true;
            case "nexus" -> PluginInfo::nexus;
            case "thirdparty", "third-party" -> p -> !p.nexus();
            case "disabled" -> p -> !p.enabled();
            case "problems" -> p -> issues.stream().anyMatch(i -> i.plugin().equalsIgnoreCase(p.name()));
            default -> p -> p.name().toLowerCase(Locale.ROOT).contains(f);
        };
    }

    // ---- /pm info <plugin> ----

    private void info(CommandContext ctx) {
        ServerSnapshot snapshot = plugin.snapshot();
        Optional<PluginInfo> found = resolve(ctx, snapshot, ctx.arg(0));
        if (found.isEmpty()) {
            return;
        }
        PluginInfo p = found.get();
        int max = Math.max(1, plugin.settings().getInt("display.max-listed", 15));
        ctx.reply("info.header", Placeholders.create().add("name", p.name()).add("version", p.version())
                .parsed("state", text(p.enabled() ? "state-enabled" : "state-disabled")));
        ctx.reply("info.source", Placeholders.create().parsed("source", text(p.nexus() ? "source-nexus" : "source-third"))
                .add("index", p.loadIndex() + 1));
        ctx.reply("info.main", Placeholders.create().add("main", orDash(p.mainClass())).add("api", orDash(p.apiVersion())));
        if (!p.description().isBlank()) {
            ctx.reply("info.description", Placeholders.of("description", p.description()));
        }
        if (!p.authors().isEmpty()) {
            ctx.reply("info.authors", Placeholders.of("authors", String.join(", ", p.authors())));
        }
        if (!p.website().isBlank()) {
            ctx.reply("info.website", Placeholders.of("website", p.website()));
        }
        listLine(ctx, "info.requires", p.hardDepends());
        listLine(ctx, "info.optional", p.softDepends());
        listLine(ctx, "info.load-before", p.loadBefore());
        listLine(ctx, "info.provides", p.provides());
        listLine(ctx, "info.required-by", DependencyAnalyzer.requiredBy(snapshot, p.name(), true));
        listLine(ctx, "info.used-by", DependencyAnalyzer.requiredBy(snapshot, p.name(), false));
        counted(ctx, "info.commands", p.commands(), max);
        counted(ctx, "info.permissions", p.permissions(), max);
        for (DependencyIssue issue : DependencyAnalyzer.analyze(snapshot)) {
            if (issue.type().problem() && issue.plugin().equalsIgnoreCase(p.name())) {
                ctx.reply("info.problem", Placeholders.of("detail", issue.detail()));
            }
        }
    }

    // ---- /pm dependencies [plugin|notes] ----

    private void dependencies(CommandContext ctx) {
        ServerSnapshot snapshot = plugin.snapshot();
        List<DependencyIssue> all = DependencyAnalyzer.analyze(snapshot);
        String arg = ctx.arg(0, "");
        if (!arg.isEmpty() && !arg.equalsIgnoreCase("notes")) {
            Optional<PluginInfo> found = resolve(ctx, snapshot, arg);
            if (found.isEmpty()) {
                return;
            }
            PluginInfo p = found.get();
            ctx.reply("dependencies.plugin-header", Placeholders.of("name", p.name()));
            listLine(ctx, "info.requires", p.hardDepends());
            listLine(ctx, "info.optional", p.softDepends());
            listLine(ctx, "info.required-by", DependencyAnalyzer.requiredBy(snapshot, p.name(), true));
            listLine(ctx, "info.used-by", DependencyAnalyzer.requiredBy(snapshot, p.name(), false));
            boolean any = false;
            for (DependencyIssue issue : all) {
                if (issue.plugin().equalsIgnoreCase(p.name()) || issue.other().equalsIgnoreCase(p.name())) {
                    ctx.reply(issue.type().problem() ? "dependencies.problem" : "dependencies.note",
                            Placeholders.of("detail", issue.detail()));
                    any = true;
                }
            }
            if (!any) {
                ctx.reply("dependencies.clean");
            }
            return;
        }
        boolean notes = arg.equalsIgnoreCase("notes");
        List<DependencyIssue> problems = all.stream().filter(i -> i.type().problem()).toList();
        List<DependencyIssue> noteList = all.stream().filter(i -> !i.type().problem()).toList();
        if (!notes) {
            ctx.reply("dependencies.header", Placeholders.of("problems", problems.size(), "notes", noteList.size()));
            if (problems.isEmpty()) {
                ctx.reply("dependencies.clean");
            }
            problems.forEach(i -> ctx.reply("dependencies.problem", Placeholders.of("detail", i.detail())));
            if (!snapshot.unreadableJars().isEmpty()) {
                ctx.reply("dependencies.jars-unreadable", Placeholders.of("list", String.join(", ", snapshot.unreadableJars())));
            }
            if (!noteList.isEmpty()) {
                ctx.reply("dependencies.notes-hint", Placeholders.of("label", ctx.label()));
            }
        } else {
            ctx.reply("dependencies.header", Placeholders.of("problems", problems.size(), "notes", noteList.size()));
            noteList.forEach(i -> ctx.reply("dependencies.note", Placeholders.of("detail", i.detail())));
        }
    }

    // ---- /pm integrations [plugin] ----

    private void integrations(CommandContext ctx) {
        ServerSnapshot snapshot = plugin.snapshot();
        String arg = ctx.arg(0, "");
        if (!arg.isEmpty()) {
            Optional<KnownPlugin> known = plugin.integrations().find(arg);
            if (known.isEmpty()) {
                ctx.reply("integrations.unknown", Placeholders.of("name", arg, "list", String.join(", ",
                        plugin.integrations().known().stream().map(KnownPlugin::id).toList())));
                return;
            }
            integrationDetail(ctx, plugin.integrations().evaluate(known.get(), snapshot));
            return;
        }
        List<IntegrationStatus> all = plugin.integrations().evaluate(snapshot);
        long installed = all.stream().filter(s -> s.level() != SupportLevel.NOT_INSTALLED).count();
        ctx.reply("integrations.header", Placeholders.of("installed", installed, "total", all.size()));
        for (IntegrationStatus status : all) {
            if (status.level() == SupportLevel.NOT_INSTALLED) {
                ctx.reply("integrations.line-missing", Placeholders.of("name", status.plugin().id()));
                continue;
            }
            ctx.reply("integrations.line", Placeholders.create().add("name", status.plugin().id())
                    .parsed("level", levelText(status.level()))
                    .add("versions", String.join(", ", status.installed()))
                    .parsed("note", status.testedNote().isEmpty() ? "" : plugin.messages().text("integrations.note", "", null)
                            .replace("<text>", status.testedNote())));
        }
        List<Finding> findings = ConflictDetector.detect(plugin.getServer(), snapshot);
        if (findings.isEmpty()) {
            ctx.reply("integrations.no-findings");
            return;
        }
        ctx.reply("integrations.findings-header", Placeholders.of("count", findings.size()));
        for (Finding finding : findings) {
            ctx.reply("integrations.finding", Placeholders.of("detail", finding.detail()));
            if (!finding.advice().isEmpty()) {
                ctx.reply("integrations.finding-advice", Placeholders.of("advice", finding.advice()));
            }
        }
    }

    private void integrationDetail(CommandContext ctx, IntegrationStatus status) {
        ctx.reply("integrations.detail-header", Placeholders.create().add("name", status.plugin().id())
                .parsed("level", levelText(status.level())));
        ctx.reply("integrations.detail-name", Placeholders.create()
                .add("names", String.join(", ", status.plugin().pluginNames()))
                .parsed("verified", text(status.plugin().nameVerified() ? "integrations.name-verified" : "integrations.name-unverified")));
        if (status.level() == SupportLevel.NOT_INSTALLED) {
            return;
        }
        ctx.reply("integrations.detail-installed", Placeholders.of("list", String.join(", ", status.installed())));
        if (!status.nexusHook().isEmpty()) {
            ctx.reply("integrations.hook", Placeholders.of("state", status.nexusHook()));
        }
        if (!status.testedNote().isEmpty()) {
            ctx.reply("integrations.note", Placeholders.of("text", status.testedNote()));
        }
        if (!status.hasAdapter()) {
            ctx.reply("integrations.detail-no-adapter");
        } else if (!status.enabled()) {
            ctx.reply("integrations.detail-adapter-off");
        }
        status.checks().forEach(c -> ctx.reply(c.passed() ? "integrations.check-ok" : "integrations.check-fail",
                Placeholders.of("feature", c.feature(), "detail", c.detail())));
    }

    private String levelText(SupportLevel level) {
        return text("level." + level.name().toLowerCase(Locale.ROOT));
    }

    // ---- /pm errors ----

    private void errors(CommandContext ctx) {
        ErrorMonitor monitor = plugin.errors();
        if (monitor == null) {
            ctx.reply("errors.disabled");
            return;
        }
        List<String> args = new ArrayList<>(List.of(ctx.args()));
        if (!args.isEmpty() && args.get(0).equalsIgnoreCase("show")) {
            showError(ctx, monitor, args.size() > 1 ? args.get(1) : "");
            return;
        }
        if (!args.isEmpty() && args.get(0).equalsIgnoreCase("clear")) {
            clearErrors(ctx, monitor, args.subList(1, args.size()));
            return;
        }
        int page = 1;
        if (!args.isEmpty() && args.get(args.size() - 1).matches("\\d{1,6}")) {
            page = Math.max(1, Integer.parseInt(args.remove(args.size() - 1)));
        }
        String filter = args.isEmpty() ? "" : args.get(0);
        List<ErrorGroup> groups = monitor.collector().groups().stream()
                .filter(g -> filter.isEmpty() || g.plugin().equalsIgnoreCase(filter)).toList();
        if (groups.isEmpty()) {
            ctx.reply("errors.empty", Placeholders.of("filter", filter.isEmpty() ? "" : " for " + filter));
            return;
        }
        int pageSize = Math.max(1, plugin.settings().getInt("errors.page-size", 8));
        int pages = (groups.size() + pageSize - 1) / pageSize;
        page = Math.min(page, pages);
        ctx.reply("errors.header", Placeholders.create().add("groups", groups.size())
                .add("occurrences", monitor.collector().totalOccurrences()).add("page", page).add("pages", pages));
        long now = System.currentTimeMillis();
        for (ErrorGroup g : groups.subList((page - 1) * pageSize, Math.min(groups.size(), page * pageSize))) {
            ctx.reply("errors.line", Placeholders.create().add("level", g.level()).add("id", g.id()).add("count", g.count())
                    .add("plugin", g.plugin().isEmpty() ? "?" : g.plugin())
                    .parsed("method", text(methodKey(g.method())))
                    .add("text", g.exception().isEmpty() ? g.message() : shortName(g.exception()) + ": " + g.message())
                    .add("ago", ago(now - g.lastSeen())));
        }
        ctx.reply("errors.note-sensitive");
    }

    private void showError(CommandContext ctx, ErrorMonitor monitor, String id) {
        Optional<ErrorGroup> found = monitor.collector().groups().stream().filter(g -> g.id().equalsIgnoreCase(id)).findFirst();
        if (found.isEmpty()) {
            ctx.reply("errors.no-such-id", Placeholders.of("id", id));
            return;
        }
        ErrorGroup g = found.get();
        long now = System.currentTimeMillis();
        ctx.reply("errors.detail-header", Placeholders.of("id", g.id(), "level", g.level(), "count", g.count()));
        ctx.reply("errors.detail-plugin", Placeholders.create().add("plugin", g.plugin().isEmpty() ? "?" : g.plugin())
                .parsed("method", text(methodKey(g.method()))));
        ctx.reply("errors.detail-times", Placeholders.of("first", ago(now - g.firstSeen()), "last", ago(now - g.lastSeen())));
        ctx.reply("errors.detail-message", Placeholders.of("text", g.message()));
        if (!g.stack().isEmpty()) {
            for (String line : g.stack().split("\n")) {
                ctx.reply("errors.detail-stack", Placeholders.of("line", line));
            }
        }
        ctx.reply("errors.note-sensitive");
    }

    private void clearErrors(CommandContext ctx, ErrorMonitor monitor, List<String> args) {
        if (!plugin.nexus().permissions().has(ctx.sender(), "pluginmanager.errors.clear")) {
            ctx.coreMessages().send(ctx.sender(), "general.no-permission");
            return;
        }
        boolean confirm = !args.isEmpty() && args.get(args.size() - 1).equalsIgnoreCase("confirm");
        List<String> rest = confirm ? args.subList(0, args.size() - 1) : args;
        String pluginName = rest.isEmpty() ? null : rest.get(0);
        String filterText = pluginName == null ? "" : " of " + pluginName;
        long count = monitor.collector().groups().stream()
                .filter(g -> pluginName == null || g.plugin().equalsIgnoreCase(pluginName)).count();
        if (!confirm) {
            ctx.reply("errors.clear-confirm", Placeholders.create().add("count", count).add("filter", filterText)
                    .add("label", ctx.label()).add("args", pluginName == null ? "" : pluginName + " "));
            return;
        }
        int removed = monitor.clear(pluginName);
        plugin.nexus().audit().record(ctx.sender(), plugin, "pluginmanager.errors.clear",
                pluginName == null ? "all" : pluginName, removed + " removed");
        ctx.reply("errors.cleared", Placeholders.of("count", removed, "filter", filterText));
    }

    private static String methodKey(Attribution.Method method) {
        return "errors.method-" + method.name().toLowerCase(Locale.ROOT).replace("_trace", "");
    }

    private static String shortName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    private String ago(long millis) {
        return plugin.nexus().time().formatSeconds(Math.max(0, millis / 1000));
    }

    // ---- /pm performance ----

    private void performance(CommandContext ctx) {
        ServerMetrics m = ServerMetrics.read(plugin.getServer());
        String na = text("performance.unavailable");
        ctx.reply("performance.header");
        ctx.reply("performance.tps", Placeholders.of("one", number(m.tps1m(), na), "five", number(m.tps5m(), na),
                "fifteen", number(m.tps15m(), na)));
        ctx.reply("performance.mspt", Placeholders.of("mspt", number(m.msptAverage(), na)));
        ctx.reply("performance.memory", Placeholders.create().add("used", m.usedMemoryMb()).add("max", m.maxMemoryMb())
                .add("percent", m.maxMemoryMb() <= 0 ? 0 : m.usedMemoryMb() * 100 / m.maxMemoryMb()));
        ctx.reply("performance.uptime", Placeholders.of("uptime", plugin.nexus().time().formatSeconds(m.uptimeSeconds()),
                "players", m.onlinePlayers()));
        for (ServerMetrics.WorldMetrics w : m.worlds()) {
            ctx.reply("performance.world", Placeholders.create().add("name", w.name()).add("chunks", count(w.chunks(), na))
                    .add("entities", count(w.entities(), na)).add("tiles", count(w.tileEntities(), na))
                    .add("players", count(w.players(), na)));
        }
        ctx.reply("performance.database", Placeholders.of("type", plugin.nexus().database().type().name(),
                "pool", plugin.nexus().database().poolStats()));
        ctx.reply(plugin.getServer().getPluginManager().isPluginEnabled("spark") ? "performance.spark-yes" : "performance.spark-no");
    }

    private static String number(java.util.OptionalDouble value, String na) {
        return value.isPresent() ? String.format(Locale.ROOT, "%.2f", value.getAsDouble()) : na;
    }

    private static String count(int value, String na) {
        return value < 0 ? na : String.valueOf(value);
    }

    // ---- helpers ----

    /** Resolves a name to one plugin, telling the sender when there is none or several. */
    private Optional<PluginInfo> resolve(CommandContext ctx, ServerSnapshot snapshot, String name) {
        Optional<PluginInfo> exact = snapshot.exact(name);
        if (exact.isPresent()) {
            return exact;
        }
        List<PluginInfo> prefix = snapshot.startingWith(name);
        if (prefix.size() == 1) {
            return Optional.of(prefix.get(0));
        }
        if (prefix.isEmpty()) {
            ctx.reply("no-such-plugin", Placeholders.of("name", name));
        } else {
            ctx.reply("ambiguous-plugin", Placeholders.of("name", name, "list",
                    String.join(", ", prefix.stream().map(PluginInfo::name).toList())));
        }
        return Optional.empty();
    }

    private void listLine(CommandContext ctx, String key, List<String> values) {
        if (!values.isEmpty()) {
            ctx.reply(key, Placeholders.of("list", String.join(", ", values)));
        }
    }

    private void counted(CommandContext ctx, String key, List<String> values, int max) {
        if (values.isEmpty()) {
            return;
        }
        String list = String.join(", ", values.subList(0, Math.min(max, values.size())));
        if (values.size() > max) {
            list += plugin.messages().text("info.more", "", null).replace("<count>", String.valueOf(values.size() - max));
        }
        ctx.reply(key, Placeholders.of("count", values.size(), "list", list));
    }

    private String text(String key) {
        return plugin.messages().text(key, key, null);
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    private static List<String> names(ServerSnapshot snapshot) {
        return snapshot.plugins().stream().map(PluginInfo::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private static List<String> filter(String prefix, List<String> options) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(p)).toList();
    }

}
