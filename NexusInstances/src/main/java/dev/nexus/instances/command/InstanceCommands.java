package dev.nexus.instances.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.instances.CreateResult;
import dev.nexus.instances.Instance;
import dev.nexus.instances.InstanceManager;
import dev.nexus.instances.InstanceTemplate;
import dev.nexus.instances.NexusInstances;
import dev.nexus.instances.menu.InstancesMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Registers /instance. */
public final class InstanceCommands {

    private InstanceCommands() {
    }

    public static void registerAll(NexusInstances plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    /** The message key for a failed create. */
    public static String errorKey(CreateResult.Status s) {
        return "error." + s.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static NexusCommand build(NexusInstances plugin) {
        MessageBundle msg = plugin.messages();
        InstanceManager mgr = plugin.manager();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "instance", "instance", List.of("inst", "instances"),
                "nexusinstances.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new InstancesMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            List<Instance> list = mgr.active();
            msg.send(ctx.sender(), "info.list-header", Placeholders.create().add("count", list.size()).add("queued", mgr.queued()).add("used", mgr.used())
                    .add("max", mgr.settings().maxActive()));
            for (Instance i : list) {
                msg.send(ctx.sender(), "info.line", Placeholders.create().add("id", i.id()).add("template", i.template().name()).add("players", i.players())
                        .add("max", i.template().maxPlayers()));
            }
            if (list.isEmpty()) {
                msg.send(ctx.sender(), "info.none");
            }
        }));
        cmd.addSub(SubCommand.of("templates").executes(ctx -> {
            msg.send(ctx.sender(), "info.templates-header");
            for (InstanceTemplate t : plugin.templates().values()) {
                msg.send(ctx.sender(), "info.template-line", Placeholders.of("name", t.name(), "display", t.display(), "max", t.maxPlayers()));
            }
        }));
        cmd.addSub(SubCommand.of("create").permission("nexusinstances.create").minArgs(1).executes(ctx -> {
            if (!ctx.isPlayer()) {
                msg.send(ctx.sender(), "error.need-player");
                return;
            }
            Player p = ctx.player();
            if (!plugin.templates().containsKey(ctx.arg(0).toLowerCase(Locale.ROOT))) {
                msg.send(p, "error.unknown-template", Placeholders.of("name", ctx.arg(0)));
                return;
            }
            Set<UUID> allowed = new java.util.HashSet<>();
            allowed.add(p.getUniqueId());
            for (int i = 1; i < ctx.size(); i++) {
                Player other = Bukkit.getPlayerExact(ctx.arg(i));
                if (other != null) {
                    allowed.add(other.getUniqueId());
                }
            }
            var future = mgr.create(ctx.arg(0), p.getUniqueId(), allowed);
            if (!future.isDone()) {
                msg.send(p, "info.waiting");
            }
            future.thenAccept(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (!r.ok()) {
                    msg.send(p, errorKey(r.status()), Placeholders.of("detail", r.detail()));
                    return;
                }
                msg.send(p, "info.created", Placeholders.of("id", r.instance().id()));
                if (p.isOnline()) {
                    for (UUID id : allowed) {
                        Player member = Bukkit.getPlayer(id);
                        if (member != null) {
                            mgr.enter(member, r.instance());
                        }
                    }
                }
            }));
            plugin.nexus().audit().record(ctx.sender(), plugin, "instances.create", ctx.arg(0), "");
        }).completes((s, a) -> a.length == 1 ? new ArrayList<>(plugin.templates().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("join").permission("nexusinstances.join").minArgs(1).executes(ctx -> {
            if (!ctx.isPlayer()) {
                msg.send(ctx.sender(), "error.need-player");
                return;
            }
            var found = mgr.get(ctx.arg(0));
            if (found.isEmpty()) {
                msg.send(ctx.sender(), "error.unknown-instance", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            Instance i = found.get();
            Player p = ctx.player();
            if (!p.hasPermission("nexusinstances.join.any") && !i.allowed().contains(p.getUniqueId()) && !p.getUniqueId().equals(i.owner())) {
                msg.send(p, "error.not-allowed");
                return;
            }
            InstanceManager.EnterResult r = mgr.enter(p, i);
            msg.send(p, r == InstanceManager.EnterResult.OK ? "info.entered" : "error." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                    Placeholders.of("id", i.id()));
        }).completes((s, a) -> a.length == 1 ? mgr.active().stream().map(Instance::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("leave").executes(ctx -> {
            if (!ctx.isPlayer()) {
                msg.send(ctx.sender(), "error.need-player");
                return;
            }
            if (mgr.instanceOf(ctx.player()).isEmpty()) {
                msg.send(ctx.sender(), "error.not-in-instance");
                return;
            }
            mgr.leave(ctx.player());
            msg.send(ctx.sender(), "info.left");
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            var found = mgr.get(ctx.arg(0));
            if (found.isEmpty()) {
                msg.send(ctx.sender(), "error.unknown-instance", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            Instance i = found.get();
            String owner = i.owner() == null ? "-" : String.valueOf(Bukkit.getOfflinePlayer(i.owner()).getName());
            msg.send(ctx.sender(), "info.detail", Placeholders.create().add("id", i.id()).add("template", i.template().name())
                    .add("state", i.state().name().toLowerCase(Locale.ROOT)).add("players", i.players()).add("max", i.template().maxPlayers())
                    .add("world", i.worldName()).add("owner", owner));
        }).completes((s, a) -> a.length == 1 ? mgr.all().stream().map(Instance::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("close").permission("nexusinstances.close").minArgs(1).executes(ctx -> {
            var found = mgr.get(ctx.arg(0));
            if (found.isEmpty()) {
                msg.send(ctx.sender(), "error.unknown-instance", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            mgr.close(found.get(), "manual");
            plugin.nexus().audit().record(ctx.sender(), plugin, "instances.close", ctx.arg(0), "");
            msg.send(ctx.sender(), "info.closed", Placeholders.of("id", ctx.arg(0)));
        }).completes((s, a) -> a.length == 1 ? mgr.all().stream().map(Instance::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusinstances.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        return cmd;
    }
}
