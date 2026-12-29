package dev.nexus.graves.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.graves.Grave;
import dev.nexus.graves.GraveService;
import dev.nexus.graves.NexusGraves;
import dev.nexus.graves.menu.GraveListMenu;
import dev.nexus.graves.menu.GraveMenu;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;

/** /grave: list, track, open, remove (staff), reload. */
public final class GraveCommands {

    private GraveCommands() {
    }

    public static void registerAll(NexusGraves plugin) {
        MessageBundle msg = plugin.messages();
        GraveService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "grave", "grave", List.of("graves"), "nexusgraves.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new GraveListMenu(plugin, ctx.player().getUniqueId()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("list").playerOnly().executes(ctx -> new GraveListMenu(plugin, ctx.player().getUniqueId()).open(ctx.player())));
        cmd.addSub(SubCommand.of("track").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            Optional<Grave> g = pick(service, p, ctx.args().length > 0 ? ctx.arg(0) : null);
            if (g.isEmpty()) {
                msg.send(p, "error.none");
                return;
            }
            var w = plugin.getServer().getWorld(g.get().worldName());
            if (w == null || !w.equals(p.getWorld())) {
                msg.send(p, "track.other-world", Placeholders.of("world", g.get().worldName()));
                return;
            }
            Location at = g.get().location(w);
            p.setCompassTarget(at);
            msg.send(p, "track.ok", Placeholders.of("coords", g.get().x() + " " + g.get().y() + " " + g.get().z(), "distance", (int) p.getLocation().distance(at)));
        }).completes((s, args) -> args.length == 1 && s instanceof Player p ? refs(service, p) : List.of()));
        cmd.addSub(SubCommand.of("open").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            Optional<Grave> g = pick(service, p, ctx.args().length > 0 ? ctx.arg(0) : null);
            if (g.isEmpty()) {
                msg.send(p, "error.none");
                return;
            }
            Location at = g.get().location(plugin.getServer().getWorld(g.get().worldName()));
            boolean near = at.getWorld() != null && at.getWorld().equals(p.getWorld()) && p.getLocation().distance(at) <= service.settings().openDistance();
            if (!near && !p.hasPermission("nexusgraves.admin.others")) {
                msg.send(p, "error.too-far", Placeholders.of("distance", (int) service.settings().openDistance()));
                return;
            }
            if (service.access(p, g.get()) == GraveService.Access.DENIED) {
                msg.send(p, "error.not-yours", Placeholders.of("player", g.get().ownerName()));
                return;
            }
            new GraveMenu(plugin, g.get(), null).open(p);
        }).completes((s, args) -> args.length == 1 && s instanceof Player p ? refs(service, p) : List.of()));
        cmd.addSub(SubCommand.of("view").permission("nexusgraves.admin.view").playerOnly().minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> {
                    plugin.getServer().getScheduler().runTask(plugin, () -> new GraveListMenu(plugin, uuid).open(ctx.player()));
                })).completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("remove").permission("nexusgraves.admin.remove").minArgs(1).executes(ctx -> {
            Optional<Grave> g = service.byRef(ctx.arg(0));
            if (g.isEmpty()) {
                msg.send(ctx.sender(), "error.none");
                return;
            }
            service.close(g.get(), true);
            msg.send(ctx.sender(), "info.removed", Placeholders.of("ref", ctx.arg(0)));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusgraves.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static List<String> refs(GraveService service, Player p) {
        return service.of(p.getUniqueId()).stream().map(Grave::ref).toList();
    }

    /** The grave named by the argument, else the newest one of the player. */
    private static Optional<Grave> pick(GraveService service, Player p, String ref) {
        if (ref != null) {
            Optional<Grave> g = service.byRef(ref);
            if (g.isPresent() && (g.get().owner().equals(p.getUniqueId()) || p.hasPermission("nexusgraves.admin.others"))) {
                return g;
            }
            return Optional.empty();
        }
        List<Grave> mine = service.of(p.getUniqueId());
        return mine.isEmpty() ? Optional.empty() : Optional.of(mine.get(mine.size() - 1));
    }
}
