package dev.nexus.permissions.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.PermissionsManager;
import dev.nexus.permissions.PermissionsManager.Result;
import dev.nexus.permissions.menu.RoleMenu;
import dev.nexus.permissions.menu.RolesMenu;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.roles.RoleTemplates;
import org.bukkit.Bukkit;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** /roles: the roles panel and quick commands to create roles and give or take them. */
public final class RolesCommand {

    private RolesCommand() {
    }

    public static void registerAll(NexusPermissions plugin) {
        MessageBundle msg = plugin.messages();
        PermissionsManager m = plugin.manager();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "roles", "roles",
                List.of("nroles", "ranks"), "nexusperms.command.roles", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new RolesMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("edit").playerOnly().minArgs(1).executes(ctx -> {
            String role = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (m.group(role).isEmpty()) {
                msg.send(ctx.sender(), "result.no-group", Placeholders.of("group", role));
                return;
            }
            new RoleMenu(plugin, role).parent(new RolesMenu(plugin)).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? List.copyOf(m.groups().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("create").permission("nexusperms.command.group").minArgs(1).executes(ctx -> {
            String name = ctx.arg(0).toLowerCase(Locale.ROOT);
            RoleTemplates.Template template = null;
            if (ctx.size() >= 2) {
                template = plugin.roleTemplates().get(ctx.arg(1)).orElse(null);
                if (template == null) {
                    msg.send(ctx.sender(), "roles.unknown-template", Placeholders.of("template", ctx.arg(1),
                            "templates", String.join(", ", plugin.roleTemplates().all().stream().map(RoleTemplates.Template::id).toList())));
                    return;
                }
            }
            if (!Group.validName(name)) {
                msg.send(ctx.sender(), "result.invalid-name");
                return;
            }
            RoleTemplates.Template picked = template;
            var refused = RoleTemplates.refused(picked, m, plugin.roleGuard(), ctx.sender());
            if (!refused.isEmpty()) {
                msg.send(ctx.sender(), "roles.escalation-template", Placeholders.create().parsed("template", picked.name()).add("nodes",
                        String.join(", ", refused.stream().map(r -> r.node().key()).limit(8).toList()) + (refused.size() > 8 ? ", ..." : "")));
                return;
            }
            if (!dev.nexus.permissions.menu.RoleSupport.mayWeigh(plugin, ctx.sender(), null, picked == null ? 0 : picked.weight())) {
                return;
            }
            CompletableFuture<Result> future = RoleTemplates.create(m, name, picked);
            future.whenComplete((r, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (e != null) {
                    msg.send(ctx.sender(), "result.failed");
                } else if (r != Result.OK) {
                    msg.send(ctx.sender(), "result." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("group", name));
                } else {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "perms.role.create", name, picked == null ? "blank" : "template " + picked.id());
                    msg.send(ctx.sender(), "roles.created", Placeholders.create().add("role", name).parsed("template",
                            picked == null ? "" : msg.file().getString("roles.template-suffix", "").replace("<name>", picked.name())));
                }
            }));
        }).completes((s, a) -> a.length == 2 ? plugin.roleTemplates().all().stream().map(RoleTemplates.Template::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("templates").executes(ctx -> {
            msg.send(ctx.sender(), "roles.list-header");
            for (RoleTemplates.Template t : plugin.roleTemplates().all()) {
                msg.send(ctx.sender(), "roles.list-entry", Placeholders.create().add("id", t.id()).parsed("name", t.name())
                        .add("weight", t.weight()).add("count", RoleTemplates.nodes(t, m).size()));
            }
        }));
        cmd.addSub(SubCommand.of("give").permission("nexusperms.command.user").minArgs(2).executes(ctx -> change(plugin, ctx, true))
                .completes(memberCompleter(plugin)));
        cmd.addSub(SubCommand.of("remove").permission("nexusperms.command.user").minArgs(2).executes(ctx -> change(plugin, ctx, false))
                .completes(memberCompleter(plugin)));
        plugin.nexus().commands().register(cmd);
    }

    private static java.util.function.BiFunction<org.bukkit.command.CommandSender, String[], List<String>> memberCompleter(NexusPermissions plugin) {
        return (sender, args) -> {
            if (args.length == 1) {
                return Bukkit.getOnlinePlayers().stream().map(p -> p.getName()).toList();
            }
            return args.length == 2 ? List.copyOf(plugin.manager().groups().keySet()) : List.of();
        };
    }

    private static void change(NexusPermissions plugin, CommandContext ctx, boolean give) {
        MessageBundle msg = plugin.messages();
        String role = ctx.arg(1).toLowerCase(Locale.ROOT);
        if (plugin.manager().group(role).isEmpty()) {
            msg.send(ctx.sender(), "result.no-group", Placeholders.of("group", role));
            return;
        }
        String who = ctx.arg(0);
        plugin.manager().resolve(who).whenComplete((id, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (e != null || id == null || id.isEmpty()) {
                msg.send(ctx.sender(), "roles.unknown-player", Placeholders.of("player", who));
                return;
            }
            if (give && ctx.sender() instanceof org.bukkit.entity.Player && !plugin.roleGuard().unrestricted(ctx.sender())
                    && !dev.nexus.permissions.menu.RoleSupport.mayHandOut(plugin, ctx.sender(), role)) {
                return;
            }
            if (!give && !dev.nexus.permissions.menu.RoleSupport.mayDrop(plugin, ctx.sender(), role)) {
                return;
            }
            PermNode node = PermNode.parent(role);
            CompletableFuture<Result> future = give ? plugin.manager().setUserNode(id.get(), node)
                    : plugin.manager().unsetUserNode(id.get(), node);
            future.whenComplete((r, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (err != null) {
                    msg.send(ctx.sender(), "result.failed");
                } else if (r != Result.OK) {
                    msg.send(ctx.sender(), "result." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("group", role, "player", who));
                } else {
                    plugin.nexus().audit().record(ctx.sender(), plugin, give ? "perms.role.member.add" : "perms.role.member.remove", who, role);
                    msg.send(ctx.sender(), give ? "roles.member-added" : "roles.member-removed", Placeholders.of("player", who, "role", role));
                }
            }));
        }));
    }
}
