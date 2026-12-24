package dev.nexus.permissions.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.TimeFormatter;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.PermissionsManager;
import dev.nexus.permissions.PermissionsManager.Result;
import dev.nexus.permissions.menu.RoleSupport;
import dev.nexus.permissions.model.Calculator;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.Track;
import dev.nexus.permissions.model.User;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * {@code /perms} (name and aliases in config.yml). Syntax follows the usual permission plugin layout:
 * <pre>
 * /perms user &lt;player&gt; permission set|settemp|unset &lt;node&gt; [true|false] [duration] [server=x] [world=y]
 * /perms user &lt;player&gt; parent add|addtemp|remove|set &lt;group&gt; [duration] [server=x] [world=y]
 * /perms user &lt;player&gt; meta setprefix|setsuffix|set|unset|clear ...
 * /perms group &lt;group&gt; permission|parent|meta ... , setweight, setdisplayname, info, members
 * /perms track &lt;track&gt; append|insert|remove|info ; /perms promote|demote &lt;player&gt; &lt;track&gt;
 * </pre>
 * Every change is written to the database, synced to the other servers and recorded in the admin log.
 */
public final class PermsCommand {

    private PermsCommand() {
    }

    public static void registerAll(NexusPermissions plugin) {
        NexusAPI nexus = plugin.nexus();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "perms", "perms",
                List.of("nperms", "np"), "nexusperms.command.use", msg);
        if (cmd == null) {
            return;
        }
        PermissionsManager m = plugin.manager();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer() && plugin.nexus().permissions().has(ctx.sender(), "nexusperms.command.editor")) {
                dev.nexus.permissions.menu.PermsMenus.openGroups(plugin, ctx.player(), 0);
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("info").permission("nexusperms.command.view").executes(ctx ->
                msg.send(ctx.sender(), "info", Placeholders.of("groups", m.groups().size(), "tracks", m.tracks().size())
                        .add("server", m.settings().server()).add("default", m.settings().defaultGroup())
                        .add("storage", plugin.nexus().database().type().name())
                        .add("sync", msg.file().getString(plugin.store().isMysql() ? "word.on" : "word.off", "")))));
        cmd.addSub(SubCommand.of("groups").aliases("listgroups").permission("nexusperms.command.view").executes(ctx -> {
            msg.send(ctx.sender(), "list.groups-header", Placeholders.of("count", m.groups().size()));
            m.groups().values().stream().sorted(Comparator.comparingInt(Group::weight).reversed().thenComparing(Group::name))
                    .forEach(g -> msg.send(ctx.sender(), "list.group", Placeholders.of("group", g.name(), "weight", g.weight())
                            .add("display", g.display()).parsed("chat_prefix", chatOf(m, g.name(), true))));
        }));
        cmd.addSub(SubCommand.of("tracks").aliases("listtracks").permission("nexusperms.command.view").executes(ctx -> {
            msg.send(ctx.sender(), "list.tracks-header", Placeholders.of("count", m.tracks().size()));
            m.tracks().values().forEach(t -> msg.send(ctx.sender(), "list.track", Placeholders.of("track", t.name(),
                    "groups", t.groups().isEmpty() ? "-" : String.join(" > ", t.groups()))));
        }));
        cmd.addSub(SubCommand.of("creategroup").permission("nexusperms.command.group").minArgs(1).executes(ctx -> {
            int weight = ctx.size() >= 2 ? ctx.intArg(1, -100000, 100000).orElse(Integer.MIN_VALUE) : 0;
            if (weight == Integer.MIN_VALUE || !RoleSupport.mayWeigh(plugin, ctx.sender(), null, weight)) {
                return;
            }
            done(plugin, ctx, m.createGroup(ctx.arg(0), weight), "group.created", "perms.group.create", ctx.arg(0),
                    "weight " + weight, Placeholders.of("group", ctx.arg(0).toLowerCase(Locale.ROOT), "weight", weight));
        }));
        cmd.addSub(SubCommand.of("deletegroup").permission("nexusperms.command.group").minArgs(1).executes(ctx -> {
            String g = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (m.group(g).isEmpty()) {
                reply(plugin, ctx.sender(), Result.NO_GROUP, Placeholders.of("group", g));
                return;
            }
            if (!(ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("confirm"))) {
                msg.send(ctx.sender(), "group.delete-confirm", Placeholders.of("group", g, "label", ctx.label()));
                return;
            }
            if (!RoleSupport.mayDrop(plugin, ctx.sender(), g)) {
                return;
            }
            done(plugin, ctx, m.deleteGroup(g), "group.deleted", "perms.group.delete", g, "", Placeholders.of("group", g));
        }).completes(groupNames(m)));
        cmd.addSub(SubCommand.of("createtrack").permission("nexusperms.command.track").minArgs(1).executes(ctx ->
                done(plugin, ctx, m.createTrack(ctx.arg(0)), "track.created", "perms.track.create", ctx.arg(0), "",
                        Placeholders.of("track", ctx.arg(0).toLowerCase(Locale.ROOT)))));
        cmd.addSub(SubCommand.of("deletetrack").permission("nexusperms.command.track").minArgs(1).executes(ctx -> {
            String t = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (!(ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("confirm"))) {
                msg.send(ctx.sender(), "track.delete-confirm", Placeholders.of("track", t, "label", ctx.label()));
                return;
            }
            done(plugin, ctx, m.deleteTrack(t), "track.deleted", "perms.track.delete", t, "", Placeholders.of("track", t));
        }).completes((s, a) -> a.length == 1 ? new ArrayList<>(m.tracks().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("group").aliases("g").permission("nexusperms.command.view").minArgs(1)
                .executes(ctx -> group(plugin, ctx)).completes(groupCompleter(m)));
        cmd.addSub(SubCommand.of("user").aliases("u").permission("nexusperms.command.view").minArgs(1)
                .executes(ctx -> user(plugin, ctx)).completes(userCompleter(m)));
        cmd.addSub(SubCommand.of("track").aliases("t").permission("nexusperms.command.view").minArgs(1)
                .executes(ctx -> track(plugin, ctx)).completes((s, a) -> {
                    if (a.length == 1) {
                        return new ArrayList<>(m.tracks().keySet());
                    }
                    if (a.length == 2) {
                        return List.of("info", "append", "insert", "remove");
                    }
                    return a.length == 3 ? new ArrayList<>(m.groups().keySet()) : List.of();
                }));
        cmd.addSub(SubCommand.of("promote").permission("nexusperms.command.promote").minArgs(2)
                .executes(ctx -> promote(plugin, ctx, ctx.arg(0), ctx.arg(1), true, rest(ctx, 2)))
                .completes(promoteCompleter(m)));
        cmd.addSub(SubCommand.of("demote").permission("nexusperms.command.promote").minArgs(2)
                .executes(ctx -> promote(plugin, ctx, ctx.arg(0), ctx.arg(1), false, rest(ctx, 2)))
                .completes(promoteCompleter(m)));
        cmd.addSub(SubCommand.of("check").permission("nexusperms.command.view").minArgs(2).executes(ctx ->
                user(plugin, ctx.sender(), ctx.label(), ctx.arg(0), new String[]{"check", ctx.arg(1)})).completes(userCompleter(m)));
        cmd.addSub(SubCommand.of("editor").aliases("gui", "menu").permission("nexusperms.command.editor").playerOnly()
                .executes(ctx -> dev.nexus.permissions.menu.PermsMenus.openGroups(plugin, ctx.player(), 0)));
        cmd.addSub(SubCommand.of("sync").permission("nexusperms.command.sync").executes(ctx -> {
            msg.send(ctx.sender(), "sync.started");
            plugin.nexus().database().runAsync(c -> plugin.store().logChange(c, dev.nexus.permissions.storage.PermissionStore.ALL,
                    "*", m.instance())).thenCompose(v -> m.reloadEverything()).whenComplete((v, e) ->
                    Bukkit.getScheduler().runTask(plugin, () -> msg.send(ctx.sender(), e == null ? "sync.done" : "error.failed")));
        }));
        cmd.addSub(SubCommand.of("export").permission("nexusperms.command.export").executes(ctx ->
                dev.nexus.permissions.io.Transfer.export(plugin, ctx.sender(), ctx.arg(0, null))));
        cmd.addSub(SubCommand.of("import").permission("nexusperms.command.import").minArgs(1).executes(ctx -> {
            // An import replaces groups and users wholesale, so it can't be limited node by node.
            if (!plugin.roleGuard().unrestricted(ctx.sender())) {
                ctx.coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            dev.nexus.permissions.io.Transfer.importFile(plugin, ctx.sender(), ctx.label(), ctx.arg(0),
                    ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("confirm"));
        }).completes((s, a) -> {
                    if (a.length != 1) {
                        return a.length == 2 ? List.of("confirm") : List.of();
                    }
                    return dev.nexus.permissions.io.Transfer.importable(plugin);
                }));
        cmd.addSub(SubCommand.of("reload").permission("nexusperms.command.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    // ---- group ----

    private static void group(NexusPermissions plugin, CommandContext ctx) {
        PermissionsManager m = plugin.manager();
        MessageBundle msg = plugin.messages();
        String name = ctx.arg(0).toLowerCase(Locale.ROOT);
        Optional<Group> g = m.group(name);
        if (g.isEmpty()) {
            reply(plugin, ctx.sender(), Result.NO_GROUP, Placeholders.of("group", name));
            return;
        }
        String[] a = Arrays.copyOfRange(ctx.args(), 1, ctx.size());
        String action = a.length == 0 ? "info" : a[0].toLowerCase(Locale.ROOT);
        CommandSender sender = ctx.sender();
        if (action.equals("info")) {
            Group gr = g.get();
            msg.send(sender, "group.info", Placeholders.of("group", gr.name(), "weight", gr.weight())
                    .add("display", gr.display()).add("count", gr.nodes().size()));
            sendNodes(plugin, sender, gr.nodes());
            return;
        }
        if (action.equals("members") || action.equals("listmembers")) {
            plugin.nexus().database().queryAsync(c -> plugin.store().membersOf(c, name)).thenCompose(ids -> {
                List<CompletableFuture<Optional<User>>> users = ids.stream().map(id -> m.lookup(UUID.fromString(id))).toList();
                return CompletableFuture.allOf(users.toArray(CompletableFuture[]::new))
                        .thenApply(v -> users.stream().map(CompletableFuture::join).flatMap(Optional::stream).map(User::name).sorted().toList());
            }).whenComplete((names, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (e != null) {
                    msg.send(sender, "error.failed");
                    return;
                }
                msg.send(sender, "group.members", Placeholders.of("group", name, "count", names.size())
                        .add("players", names.isEmpty() ? "-" : String.join(", ", names)));
            }));
            return;
        }
        if (!plugin.nexus().permissions().has(sender, "nexusperms.command.group")) {
            ctx.coreMessages().send(sender, "general.no-permission");
            return;
        }
        switch (action) {
            case "setweight" -> {
                if (a.length < 2 || !a[1].matches("-?\\d{1,6}")) {
                    msg.send(sender, "usage.group");
                    return;
                }
                int w = Integer.parseInt(a[1]);
                if (!RoleSupport.mayWeigh(plugin, sender, name, w)) {
                    return;
                }
                done(plugin, sender, m.setWeight(name, w), "group.weight-set", "perms.group.weight", name, String.valueOf(w),
                        Placeholders.of("group", name, "weight", w));
            }
            case "setdisplayname", "displayname" -> {
                String display = a.length < 2 ? null : String.join(" ", Arrays.copyOfRange(a, 1, a.length));
                if (display != null && display.equalsIgnoreCase("none")) {
                    display = null;
                }
                done(plugin, sender, m.setDisplayName(name, display), "group.display-set", "perms.group.display", name,
                        String.valueOf(display), Placeholders.of("group", name, "display", display == null ? name : display));
            }
            default -> holderAction(plugin, sender, ctx.label(), "group " + name, a, new GroupTarget(m, name));
        }
    }

    // ---- user ----

    private static void user(NexusPermissions plugin, CommandContext ctx) {
        user(plugin, ctx.sender(), ctx.label(), ctx.arg(0), Arrays.copyOfRange(ctx.args(), 1, ctx.size()));
    }

    private static void user(NexusPermissions plugin, CommandSender sender, String label, String who, String[] a) {
        PermissionsManager m = plugin.manager();
        MessageBundle msg = plugin.messages();
        m.resolve(who).thenCompose(uuid -> uuid.isEmpty() ? CompletableFuture.completedFuture(Optional.<User>empty())
                : m.lookup(uuid.get())).whenComplete((found, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (e != null) {
                msg.send(sender, "error.failed");
                return;
            }
            if (found.isEmpty()) {
                msg.send(sender, "error.unknown-player", Placeholders.of("player", who));
                return;
            }
            User u = found.get();
            String action = a.length == 0 ? "info" : a[0].toLowerCase(Locale.ROOT);
            Player online = Bukkit.getPlayer(u.uuid());
            String world = online != null ? online.getWorld().getName() : Bukkit.getWorlds().getFirst().getName();
            switch (action) {
                case "info" -> {
                    Calculator.Result r = m.calculate(u, world);
                    msg.send(sender, "user.info", Placeholders.of("player", u.name(), "uuid", u.uuid())
                            .add("primary", String.valueOf(r.primaryGroup())).add("groups", String.join(", ", r.groups()))
                            .parsed("chat_prefix", r.prefix() == null ? "-" : r.prefix()).parsed("chat_suffix", r.suffix() == null ? "-" : r.suffix())
                            .add("count", u.nodes().size()).add("world", world));
                    sendNodes(plugin, sender, u.nodes());
                }
                case "check" -> {
                    if (a.length < 2) {
                        msg.send(sender, "usage.user");
                        return;
                    }
                    String node = a[1].toLowerCase(Locale.ROOT);
                    Boolean v;
                    if (online != null) {
                        v = online.isPermissionSet(node) ? online.hasPermission(node) : null;
                    } else {
                        v = m.calculate(u, world).value(node);
                    }
                    msg.send(sender, v == null ? "user.check-unset" : v ? "user.check-true" : "user.check-false",
                            Placeholders.of("player", u.name(), "node", node).add("world", world));
                }
                default -> {
                    if (!plugin.nexus().permissions().has(sender, "nexusperms.command.user")) {
                        plugin.nexus().coreMessages().send(sender, "general.no-permission");
                        return;
                    }
                    if (action.equals("setprimary") || action.equals("setprimarygroup")) {
                        if (a.length < 2) {
                            msg.send(sender, "usage.user");
                            return;
                        }
                        String g = a[1].toLowerCase(Locale.ROOT);
                        done(plugin, sender, m.setPrimaryGroup(u.uuid(), g), "user.primary-set", "perms.user.primary",
                                u.name(), g, Placeholders.of("player", u.name(), "group", g));
                        return;
                    }
                    if (action.equals("promote") || action.equals("demote")) {
                        if (a.length < 2) {
                            msg.send(sender, "usage.user");
                            return;
                        }
                        promote(plugin, sender, u, a[1], action.equals("promote"), Arrays.copyOfRange(a, 2, a.length));
                        return;
                    }
                    holderAction(plugin, sender, label, "user " + u.name(), a, new UserTarget(m, u));
                }
            }
        }));
    }

    private static void promote(NexusPermissions plugin, CommandContext ctx, String who, String track, boolean up, String[] rest) {
        PermissionsManager m = plugin.manager();
        m.resolve(who).thenCompose(uuid -> uuid.isEmpty() ? CompletableFuture.completedFuture(Optional.<User>empty())
                : m.lookup(uuid.get())).whenComplete((u, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (e != null || u.isEmpty()) {
                plugin.messages().send(ctx.sender(), e != null ? "error.failed" : "error.unknown-player", Placeholders.of("player", who));
                return;
            }
            promote(plugin, ctx.sender(), u.get(), track, up, rest);
        }));
    }

    private static void promote(NexusPermissions plugin, CommandSender sender, User u, String track, boolean up, String[] rest) {
        Context c = Context.parse(rest);
        if (c.error != null) {
            plugin.messages().send(sender, "error.bad-argument", Placeholders.of("argument", c.error));
            return;
        }
        String[] out = new String[1];
        String t = track.toLowerCase(Locale.ROOT);
        if (!mayMoveOnTrack(plugin, sender, u, t, up, c)) {
            return;
        }
        plugin.manager().promote(u.uuid(), t, up, c.server, c.world, out).whenComplete((r, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (r == Result.OK) {
                String key = out[0] == null ? "user.demoted-off" : up ? "user.promoted" : "user.demoted";
                plugin.messages().send(sender, key, Placeholders.of("player", u.name(), "group", String.valueOf(out[0])).add("track", t));
                plugin.nexus().audit().record(sender, plugin, up ? "perms.user.promote" : "perms.user.demote", u.name(),
                        t + " -> " + out[0]);
            } else {
                reply(plugin, sender, r == null ? Result.FAILED : r, Placeholders.of("player", u.name(), "track", t).add("group", "-"));
            }
        }));
    }

    /**
     * A promotion or demotion swaps one group for another: the sender has to be allowed to hand out the new one and to take
     * away the old one. Mirrors how {@link PermissionsManager#promote} picks both.
     */
    private static boolean mayMoveOnTrack(NexusPermissions plugin, CommandSender sender, User u, String track, boolean up,
                                          Context c) {
        List<String> list = plugin.manager().track(track).map(Track::groups).orElse(List.of());
        int at = -1;
        for (PermNode n : u.nodes()) {
            if (n.isGroup() && n.value() && n.server().equals(c.server) && n.world().equals(c.world)) {
                at = Math.max(at, list.indexOf(n.groupName()));
            }
        }
        int next = up ? at + 1 : at - 1;
        if ((!up && at < 0) || next >= list.size()) {
            return true; // nothing changes; the manager reports why
        }
        if (next >= 0 && !RoleSupport.mayHandOut(plugin, sender, list.get(next))) {
            return false;
        }
        return at < 0 || RoleSupport.mayDrop(plugin, sender, list.get(at));
    }

    // ---- track ----

    private static void track(NexusPermissions plugin, CommandContext ctx) {
        PermissionsManager m = plugin.manager();
        MessageBundle msg = plugin.messages();
        String name = ctx.arg(0).toLowerCase(Locale.ROOT);
        Optional<Track> t = m.track(name);
        if (t.isEmpty()) {
            reply(plugin, ctx.sender(), Result.NO_TRACK, Placeholders.of("track", name));
            return;
        }
        String action = ctx.arg(1, "info").toLowerCase(Locale.ROOT);
        if (action.equals("info")) {
            msg.send(ctx.sender(), "list.track", Placeholders.of("track", name,
                    "groups", t.get().groups().isEmpty() ? "-" : String.join(" > ", t.get().groups())));
            return;
        }
        if (!plugin.nexus().permissions().has(ctx.sender(), "nexusperms.command.track")) {
            ctx.coreMessages().send(ctx.sender(), "general.no-permission");
            return;
        }
        if (ctx.size() < 3) {
            msg.send(ctx.sender(), "usage.track");
            return;
        }
        String g = ctx.arg(2).toLowerCase(Locale.ROOT);
        List<String> list = new ArrayList<>(t.get().groups());
        switch (action) {
            case "append", "add" -> list.add(g);
            case "insert" -> {
                int pos = ctx.size() >= 4 ? ctx.intArg(3, 1, list.size() + 1).orElse(-1) : -1;
                if (pos < 0) {
                    msg.send(ctx.sender(), "usage.track");
                    return;
                }
                list.add(pos - 1, g);
            }
            case "remove" -> {
                if (!list.remove(g)) {
                    reply(plugin, ctx.sender(), Result.UNCHANGED, Placeholders.of("track", name, "group", g));
                    return;
                }
            }
            default -> {
                msg.send(ctx.sender(), "usage.track");
                return;
            }
        }
        done(plugin, ctx.sender(), m.setTrackGroups(name, list), "track.updated", "perms.track." + action, name,
                String.join(">", list), Placeholders.of("track", name, "groups", String.join(" > ", list)).add("group", g));
    }

    // ---- shared: permission / parent / meta for a group or a user ----

    /** A group or a user, for the actions both have. */
    interface Target {
        String name();

        List<PermNode> nodes();

        CompletableFuture<Result> set(PermNode node);

        CompletableFuture<Result> unset(PermNode node);

        CompletableFuture<Result> clear(String type, String server, String world);

        default CompletableFuture<Result> setOnly(String group, String server, String world) {
            return CompletableFuture.completedFuture(Result.FAILED);
        }
    }

    record GroupTarget(PermissionsManager m, String name) implements Target {
        public List<PermNode> nodes() {
            return m.group(name).map(Group::nodes).orElse(List.of());
        }

        public CompletableFuture<Result> set(PermNode node) {
            return m.setGroupNode(name, node);
        }

        public CompletableFuture<Result> unset(PermNode node) {
            return m.unsetGroupNode(name, node);
        }

        public CompletableFuture<Result> clear(String type, String server, String world) {
            return m.clearGroupNodes(name, type, server, world);
        }
    }

    record UserTarget(PermissionsManager m, User user) implements Target {
        public String name() {
            return user.name();
        }

        public List<PermNode> nodes() {
            return user.nodes();
        }

        public CompletableFuture<Result> set(PermNode node) {
            return m.setUserNode(user.uuid(), node);
        }

        public CompletableFuture<Result> unset(PermNode node) {
            return m.unsetUserNode(user.uuid(), node);
        }

        public CompletableFuture<Result> clear(String type, String server, String world) {
            return m.clearUserNodes(user.uuid(), type, server, world);
        }

        @Override
        public CompletableFuture<Result> setOnly(String group, String server, String world) {
            return m.setOnlyGroup(user.uuid(), group, server, world);
        }
    }

    /** server=x / world=y / a duration, at the end of a command. */
    static final class Context {
        String server = PermNode.GLOBAL;
        String world = PermNode.GLOBAL;
        long seconds = -1;
        String error;

        static Context parse(String[] args) {
            Context c = new Context();
            for (String s : args) {
                String lower = s.toLowerCase(Locale.ROOT);
                if (lower.startsWith("server=")) {
                    c.server = lower.substring(7);
                } else if (lower.startsWith("world=")) {
                    c.world = lower.substring(6);
                } else if (c.seconds < 0 && TimeFormatter.parseSeconds(lower) > 0) {
                    c.seconds = TimeFormatter.parseSeconds(lower);
                } else {
                    c.error = s;
                }
            }
            if (!c.server.matches("[a-z0-9_.-]{1,64}") || !c.world.matches("[a-z0-9_.-]{1,64}")) {
                c.error = c.server + " / " + c.world;
            }
            return c;
        }

        PermNode apply(PermNode n) {
            PermNode out = n.withContext(server, world);
            return seconds > 0 ? out.withExpiry(System.currentTimeMillis() + seconds * 1000) : out;
        }
    }

    private static void holderAction(NexusPermissions plugin, CommandSender sender, String label, String who, String[] a,
                                     Target target) {
        MessageBundle msg = plugin.messages();
        String usage = who.startsWith("group") ? "usage.group" : "usage.user";
        if (a.length < 2) {
            msg.send(sender, usage, Placeholders.of("label", label));
            return;
        }
        String section = a[0].toLowerCase(Locale.ROOT);
        String op = a[1].toLowerCase(Locale.ROOT);
        String[] rest = Arrays.copyOfRange(a, 2, a.length);
        Placeholders ph = Placeholders.of("target", target.name(), "label", label);
        switch (section) {
            case "permission", "perm", "p" -> permission(plugin, sender, target, op, rest, ph, usage);
            case "parent", "group", "inherit" -> parent(plugin, sender, target, op, rest, ph, usage);
            case "meta" -> meta(plugin, sender, target, op, rest, ph, usage);
            default -> msg.send(sender, usage, ph);
        }
    }

    private static void permission(NexusPermissions plugin, CommandSender sender, Target target, String op, String[] rest,
                                   Placeholders ph, String usage) {
        MessageBundle msg = plugin.messages();
        if (rest.length < 1 || !validNode(rest[0])) {
            msg.send(sender, rest.length < 1 ? usage : "error.bad-node", ph.add("node", rest.length < 1 ? "" : rest[0]));
            return;
        }
        String node = rest[0].toLowerCase(Locale.ROOT);
        if (node.startsWith("group.") || node.startsWith("prefix.") || node.startsWith("suffix.") || node.startsWith("meta.")) {
            msg.send(sender, "error.use-parent-or-meta", ph.add("node", node));
            return;
        }
        boolean value = true;
        int ctxStart = 1;
        if (rest.length >= 2 && (rest[1].equalsIgnoreCase("true") || rest[1].equalsIgnoreCase("false"))) {
            value = Boolean.parseBoolean(rest[1].toLowerCase(Locale.ROOT));
            ctxStart = 2;
        }
        Context c = Context.parse(Arrays.copyOfRange(rest, ctxStart, rest.length));
        if (c.error != null) {
            msg.send(sender, "error.bad-argument", ph.add("argument", c.error));
            return;
        }
        boolean temp = op.equals("settemp");
        if (temp != (c.seconds > 0)) {
            msg.send(sender, temp ? "error.need-duration" : "error.bad-argument", ph.add("argument", temp ? "" : String.valueOf(c.seconds)));
            return;
        }
        PermNode n = c.apply(PermNode.of(node, value));
        boolean setting = op.equals("set") || op.equals("settemp");
        PermNode checked = setting ? n : target.nodes().stream().filter(x -> x.isPermission() && x.key().equals(node)
                && x.server().equals(n.server()) && x.world().equals(n.world())).findFirst().orElse(null);
        if (checked != null && !RoleSupport.mayChange(plugin, sender, checked, !setting)) {
            return;
        }
        Placeholders done = ph.add("node", node).add("value", value).add("context", contextText(plugin, n));
        switch (op) {
            case "set", "settemp" -> done(plugin, sender, target.set(n), temp ? "node.set-temp" : "node.set",
                    "perms." + kind(target) + ".set", target.name(), node + "=" + value + " " + n.contextText()
                            + (temp ? " for " + c.seconds + "s" : ""), done.add("duration", plugin.nexus().time().formatSeconds(Math.max(0, c.seconds))));
            case "unset", "unsettemp", "remove" -> done(plugin, sender, target.unset(n), "node.unset",
                    "perms." + kind(target) + ".unset", target.name(), node + " " + n.contextText(), done);
            default -> msg.send(sender, usage, ph);
        }
    }

    private static void parent(NexusPermissions plugin, CommandSender sender, Target target, String op, String[] rest,
                               Placeholders ph, String usage) {
        MessageBundle msg = plugin.messages();
        if (rest.length < 1) {
            msg.send(sender, usage, ph);
            return;
        }
        String g = rest[0].toLowerCase(Locale.ROOT);
        if (plugin.manager().group(g).isEmpty()) {
            reply(plugin, sender, Result.NO_GROUP, ph.add("group", g));
            return;
        }
        Context c = Context.parse(Arrays.copyOfRange(rest, 1, rest.length));
        if (c.error != null) {
            msg.send(sender, "error.bad-argument", ph.add("argument", c.error));
            return;
        }
        boolean temp = op.equals("addtemp");
        if (temp != (c.seconds > 0)) {
            msg.send(sender, temp ? "error.need-duration" : "error.bad-argument", ph.add("argument", temp ? "" : String.valueOf(c.seconds)));
            return;
        }
        PermNode n = c.apply(PermNode.parent(g));
        boolean adding = op.equals("add") || op.equals("addtemp") || op.equals("set");
        if (adding ? !RoleSupport.mayHandOut(plugin, sender, g) : (op.equals("remove") || op.equals("removetemp")) && !RoleSupport.mayDrop(plugin, sender, g)) {
            return;
        }
        Placeholders done = ph.add("group", g).add("context", contextText(plugin, n))
                .add("duration", plugin.nexus().time().formatSeconds(Math.max(0, c.seconds)));
        switch (op) {
            case "add", "addtemp" -> done(plugin, sender, target.set(n), temp ? "parent.added-temp" : "parent.added",
                    "perms." + kind(target) + ".parent.add", target.name(), g + " " + n.contextText() + (temp ? " for " + c.seconds + "s" : ""), done);
            case "remove", "removetemp" -> done(plugin, sender, target.unset(n), "parent.removed",
                    "perms." + kind(target) + ".parent.remove", target.name(), g + " " + n.contextText(), done);
            case "set" -> {
                if (!(target instanceof UserTarget)) {
                    msg.send(sender, usage, ph);
                    return;
                }
                // Setting the only group takes the other permanent ones in this context away.
                for (PermNode old : target.nodes()) {
                    if (old.isGroup() && !old.isTemporary() && old.server().equals(n.server()) && old.world().equals(n.world())
                            && !old.groupName().equals(n.groupName()) && !RoleSupport.mayDrop(plugin, sender, old.groupName())) {
                        return;
                    }
                }
                done(plugin, sender, target.setOnly(g, c.server, c.world), "parent.set", "perms.user.parent.set",
                        target.name(), g + " " + n.contextText(), done);
            }
            default -> msg.send(sender, usage, ph);
        }
    }

    private static void meta(NexusPermissions plugin, CommandSender sender, Target target, String op, String[] rest,
                             Placeholders ph, String usage) {
        MessageBundle msg = plugin.messages();
        switch (op) {
            case "setprefix", "setsuffix" -> {
                // setprefix <priority> <text...> [server=x] [world=y]
                if (rest.length < 2 || !rest[0].matches("\\d{1,6}")) {
                    msg.send(sender, usage, ph);
                    return;
                }
                List<String> words = new ArrayList<>();
                List<String> ctx = new ArrayList<>();
                for (int i = 1; i < rest.length; i++) {
                    String l = rest[i].toLowerCase(Locale.ROOT);
                    (l.startsWith("server=") || l.startsWith("world=") ? ctx : words).add(rest[i]);
                }
                Context c = Context.parse(ctx.toArray(String[]::new));
                String text = String.join(" ", words);
                if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                    text = text.substring(1, text.length() - 1); // "quoted" keeps a trailing space
                }
                if (c.error != null || text.length() > 200) {
                    msg.send(sender, "error.bad-argument", ph.add("argument", c.error != null ? c.error : "text"));
                    return;
                }
                int prio = Integer.parseInt(rest[0]);
                boolean prefix = op.equals("setprefix");
                String type = prefix ? "prefix." : "suffix.";
                String shown = text;
                // One prefix (or suffix) per priority: replace an existing one at the same priority and context.
                List<PermNode> same = target.nodes().stream().filter(n -> (prefix ? n.isPrefix() : n.isSuffix())
                        && n.chatPriority() == prio && n.server().equals(c.server) && n.world().equals(c.world)).toList();
                CompletableFuture<Result> chain = CompletableFuture.completedFuture(Result.OK);
                for (PermNode old : same) {
                    chain = chain.thenCompose(r -> target.unset(old));
                }
                PermNode n = c.apply(prefix ? PermNode.prefix(prio, text) : PermNode.suffix(prio, text));
                done(plugin, sender, chain.thenCompose(r -> target.set(n)), prefix ? "meta.prefix-set" : "meta.suffix-set",
                        "perms." + kind(target) + ".meta." + op, target.name(), prio + " " + text, ph.add("text", shown).add("priority", prio));
            }
            case "removeprefix", "removesuffix" -> {
                Context c = Context.parse(rest);
                if (c.error != null) {
                    msg.send(sender, "error.bad-argument", ph.add("argument", c.error));
                    return;
                }
                done(plugin, sender, target.clear(op.equals("removeprefix") ? "prefix." : "suffix.", c.server, c.world),
                        "meta.cleared", "perms." + kind(target) + ".meta." + op, target.name(), "", ph.add("type", op.substring(6)));
            }
            case "set" -> {
                if (rest.length < 2 || !rest[0].matches("[A-Za-z0-9_-]{1,64}")) {
                    msg.send(sender, usage, ph);
                    return;
                }
                Context c = Context.parse(Arrays.copyOfRange(rest, 2, rest.length));
                if (c.error != null) {
                    msg.send(sender, "error.bad-argument", ph.add("argument", c.error));
                    return;
                }
                String key = rest[0].toLowerCase(Locale.ROOT);
                List<PermNode> same = target.nodes().stream().filter(n -> n.isMeta() && n.metaKey().equals(key)
                        && n.server().equals(c.server) && n.world().equals(c.world)).toList();
                CompletableFuture<Result> chain = CompletableFuture.completedFuture(Result.OK);
                for (PermNode old : same) {
                    chain = chain.thenCompose(r -> target.unset(old));
                }
                PermNode n = c.apply(PermNode.meta(key, rest[1]));
                done(plugin, sender, chain.thenCompose(r -> target.set(n)), "meta.set", "perms." + kind(target) + ".meta.set",
                        target.name(), key + "=" + rest[1], ph.add("key", key).add("value", rest[1]));
            }
            case "unset" -> {
                if (rest.length < 1) {
                    msg.send(sender, usage, ph);
                    return;
                }
                Context c = Context.parse(Arrays.copyOfRange(rest, 1, rest.length));
                if (c.error != null) {
                    msg.send(sender, "error.bad-argument", ph.add("argument", c.error));
                    return;
                }
                String key = rest[0].toLowerCase(Locale.ROOT);
                done(plugin, sender, target.clear("meta." + key + ".", c.server, c.world), "meta.unset",
                        "perms." + kind(target) + ".meta.unset", target.name(), key, ph.add("key", key));
            }
            default -> msg.send(sender, usage, ph);
        }
    }

    // ---- helpers ----

    static boolean validNode(String node) {
        return node.length() <= 200 && node.matches("[A-Za-z0-9_.*\\-]+") && !node.startsWith(".") && !node.endsWith(".")
                && !node.contains("..");
    }

    private static String kind(Target t) {
        return t instanceof GroupTarget ? "group" : "user";
    }

    private static String contextText(NexusPermissions plugin, PermNode n) {
        String text = n.contextText();
        return text.isEmpty() ? plugin.messages().file().getString("word.global", "everywhere") : text;
    }

    static void sendNodes(NexusPermissions plugin, CommandSender sender, List<PermNode> nodes) {
        MessageBundle msg = plugin.messages();
        long now = System.currentTimeMillis();
        List<PermNode> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparing(PermNode::key));
        for (PermNode n : sorted) {
            String expiry = n.isTemporary()
                    ? msg.file().getString("word.expires-in", "expires in") + " " + plugin.nexus().time().formatSeconds(Math.max(0, (n.expiry() - now) / 1000))
                    : "";
            msg.send(sender, n.value() ? "node.line-true" : "node.line-false", Placeholders.of("node", n.key(),
                    "context", n.contextText()).add("expiry", expiry));
        }
    }

    private static String chatOf(PermissionsManager m, String group, boolean prefix) {
        Calculator.Result r = m.calculateGroup(group, Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName());
        String v = prefix ? r.prefix() : r.suffix();
        return v == null ? "" : v;
    }

    private static String[] rest(CommandContext ctx, int from) {
        return from >= ctx.size() ? new String[0] : Arrays.copyOfRange(ctx.args(), from, ctx.size());
    }

    private static void done(NexusPermissions plugin, CommandContext ctx, CompletableFuture<Result> change, String okKey,
                             String action, String target, String details, Placeholders ph) {
        done(plugin, ctx.sender(), change, okKey, action, target, details, ph);
    }

    private static void done(NexusPermissions plugin, CommandSender sender, CompletableFuture<Result> change, String okKey,
                             String action, String target, String details, Placeholders ph) {
        change.whenComplete((r, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            Result result = e != null ? Result.FAILED : r;
            if (result == Result.OK) {
                plugin.messages().send(sender, okKey, ph);
                plugin.nexus().audit().record(sender, plugin, action, target, details);
            } else {
                reply(plugin, sender, result, ph);
            }
        }));
    }

    static void reply(NexusPermissions plugin, CommandSender sender, Result result, Placeholders ph) {
        plugin.messages().send(sender, "result." + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), ph);
    }

    // ---- tab completion ----

    private static java.util.function.BiFunction<CommandSender, String[], List<String>> groupNames(PermissionsManager m) {
        return (s, a) -> a.length == 1 ? new ArrayList<>(m.groups().keySet()) : List.of();
    }

    private static final List<String> HOLDER_ACTIONS = List.of("info", "permission", "parent", "meta");

    private static java.util.function.BiFunction<CommandSender, String[], List<String>> groupCompleter(PermissionsManager m) {
        return (s, a) -> {
            if (a.length == 1) {
                return new ArrayList<>(m.groups().keySet());
            }
            if (a.length == 2) {
                List<String> out = new ArrayList<>(HOLDER_ACTIONS);
                out.addAll(List.of("members", "setweight", "setdisplayname"));
                return out;
            }
            return holderCompletions(m, Arrays.copyOfRange(a, 1, a.length), false);
        };
    }

    private static java.util.function.BiFunction<CommandSender, String[], List<String>> userCompleter(PermissionsManager m) {
        return (s, a) -> {
            if (a.length == 1) {
                return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
            }
            if (a.length == 2) {
                List<String> out = new ArrayList<>(HOLDER_ACTIONS);
                out.addAll(List.of("check", "setprimary", "promote", "demote"));
                return out;
            }
            return holderCompletions(m, Arrays.copyOfRange(a, 1, a.length), true);
        };
    }

    private static List<String> holderCompletions(PermissionsManager m, String[] a, boolean user) {
        String section = a[0].toLowerCase(Locale.ROOT);
        if (a.length == 2) {
            return switch (section) {
                case "permission", "perm", "p" -> List.of("set", "settemp", "unset");
                case "parent" -> user ? List.of("add", "addtemp", "remove", "set") : List.of("add", "addtemp", "remove");
                case "meta" -> List.of("setprefix", "setsuffix", "removeprefix", "removesuffix", "set", "unset");
                case "setprimary" -> new ArrayList<>(m.groups().keySet());
                case "promote", "demote" -> new ArrayList<>(m.tracks().keySet());
                default -> List.of();
            };
        }
        if (a.length == 3 && section.equals("parent")) {
            return new ArrayList<>(m.groups().keySet());
        }
        if (a.length == 3 && (section.equals("permission") || section.equals("perm") || section.equals("p"))) {
            String typed = a[2].toLowerCase(Locale.ROOT);
            return m.knownPermissions().stream().filter(k -> k.startsWith(typed)).sorted().limit(50).toList();
        }
        if (a.length == 4 && (section.equals("permission") || section.equals("perm") || section.equals("p"))) {
            return List.of("true", "false");
        }
        if (a.length >= 4) {
            List<String> out = new ArrayList<>(List.of("server=", "world="));
            Bukkit.getWorlds().forEach(w -> out.add("world=" + w.getName().toLowerCase(Locale.ROOT)));
            if (Arrays.stream(a).anyMatch(x -> x.equalsIgnoreCase("settemp") || x.equalsIgnoreCase("addtemp"))) {
                out.addAll(List.of("1h", "1d", "7d", "30d"));
            }
            return out;
        }
        return List.of();
    }

    private static java.util.function.BiFunction<CommandSender, String[], List<String>> promoteCompleter(PermissionsManager m) {
        return (s, a) -> a.length == 1 ? Bukkit.getOnlinePlayers().stream().map(Player::getName).toList()
                : a.length == 2 ? new ArrayList<>(m.tracks().keySet()) : List.of();
    }
}
