package dev.nexus.mounts.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mounts.MountData;
import dev.nexus.mounts.MountService;
import dev.nexus.mounts.NexusMounts;
import dev.nexus.mounts.menu.GarageMenu;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /mount: garage, call, away, dash, rename, lock, unlock, trust, untrust, give, reload. */
public final class MountCommands {

    private MountCommands() {
    }

    public static void registerAll(NexusMounts plugin) {
        MessageBundle msg = plugin.messages();
        MountService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "mount", "mount", List.of("mounts", "garage"), "nexusmounts.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new GarageMenu(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("garage").playerOnly().executes(ctx -> new GarageMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("call").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            MountData m = ctx.size() > 0 ? find(s, p, ctx.arg(0)) : s.owned(p.getUniqueId()).stream().findFirst().orElse(null);
            if (m == null) {
                ctx.reply("no-such-mount");
                return;
            }
            ctx.reply("summon." + s.summon(p, m).name().toLowerCase(), Placeholders.of("name", m.name));
        }).completes((sender, a) -> a.length == 1 && sender instanceof Player pl ? s.owned(pl.getUniqueId()).stream().map(x -> x.name).toList() : List.of()));
        cmd.addSub(SubCommand.of("away").playerOnly().executes(ctx -> {
            s.dismiss(ctx.player().getUniqueId());
            ctx.reply("away");
        }));
        cmd.addSub(SubCommand.of("dash").playerOnly().executes(ctx -> {
            if (!s.dash(ctx.player())) {
                ctx.reply("dash.tired", Placeholders.of("stamina", s.stamina(ctx.player().getUniqueId())));
            }
        }));
        cmd.addSub(SubCommand.of("rename").playerOnly().minArgs(1).executes(ctx -> {
            var out = s.outOf(ctx.player().getUniqueId());
            if (out.isEmpty()) {
                ctx.reply("none-out");
                return;
            }
            String name = ctx.joined(0);
            ctx.reply(s.rename(ctx.player(), out.get().mount(), name) ? "rename.ok" : "rename.bad", Placeholders.of("name", name));
        }));
        cmd.addSub(SubCommand.of("lock").playerOnly().executes(ctx -> {
            Entity e = lookedAt(ctx.player());
            if (e == null) {
                ctx.reply("lock.look");
                return;
            }
            ctx.reply("lock." + s.lock(ctx.player(), e).name().toLowerCase());
        }));
        cmd.addSub(SubCommand.of("unlock").playerOnly().executes(ctx -> {
            Entity e = lookedAt(ctx.player());
            if (e == null) {
                ctx.reply("lock.look");
                return;
            }
            ctx.reply(s.unlock(ctx.player(), e) ? "lock.removed" : "lock.not_yours");
        }));
        cmd.addSub(SubCommand.of("trust").playerOnly().minArgs(1).executes(ctx -> trust(ctx, s, true)));
        cmd.addSub(SubCommand.of("untrust").playerOnly().minArgs(1).executes(ctx -> trust(ctx, s, false)));
        cmd.addSub(SubCommand.of("give").permission("nexusmounts.admin.give").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            s.give(target, ctx.arg(1).toLowerCase(Locale.ROOT), 0, 0, 0).thenAccept(r -> ctx.reply("give." + r.name().toLowerCase(), Placeholders.of("player", target.getName())));
        }).completes((sender, a) -> a.length == 2 ? List.copyOf(s.kinds().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusmounts.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void trust(dev.nexus.core.command.CommandContext ctx, MountService s, boolean on) {
        OfflinePlayer friend = Bukkit.getOfflinePlayerIfCached(ctx.arg(0));
        if (friend == null) {
            ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
            return;
        }
        ctx.reply(s.setTrust(ctx.player().getUniqueId(), friend.getUniqueId(), on) ? (on ? "trust.added" : "trust.removed") : "trust.self", Placeholders.of("player", friend.getName() == null ? ctx.arg(0) : friend.getName()));
    }

    /** The horse the player is aiming at, with a little aim tolerance. */
    private static Entity lookedAt(Player p) {
        var hit = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), 6, 0.4, e -> e != p && e instanceof org.bukkit.entity.AbstractHorse);
        return hit == null ? null : hit.getHitEntity();
    }

    private static MountData find(MountService s, Player p, String key) {
        for (MountData d : s.owned(p.getUniqueId())) {
            if (d.name.equalsIgnoreCase(key) || String.valueOf(d.id).equals(key)) {
                return d;
            }
        }
        return null;
    }
}
