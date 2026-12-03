package dev.nexus.origins.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.origins.NexusOrigins;
import dev.nexus.origins.Origin;
import dev.nexus.origins.OriginActions;
import dev.nexus.origins.OriginEditor;
import dev.nexus.origins.OriginService;
import dev.nexus.origins.PlayerOrigin;
import dev.nexus.origins.menu.EditorMenu;
import dev.nexus.origins.menu.OriginEditMenu;
import dev.nexus.origins.menu.OriginMenu;
import dev.nexus.origins.menu.SelectMenu;
import dev.nexus.origins.menu.StatsMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /origin (aliases /origins, /norigin). Name and aliases come from config.yml. */
public final class OriginCommands {

    private static final String OTHERS = "nexusorigins.stats.others";

    private OriginCommands() {
    }

    public static void registerAll(NexusOrigins plugin) {
        plugin.nexus().commands().register(origin(plugin));
    }

    static NexusCommand origin(NexusOrigins plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "origin", "origin",
                List.of("origins", "norigin"), "nexusorigins.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        var msg = plugin.messages();
        var core = plugin.nexus().coreMessages();
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                return;
            }
            Origin current = plugin.origins().origin(ctx.player().getUniqueId());
            if (current == null) {
                new SelectMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                new OriginMenu(plugin, ctx.player(), current).parent(new SelectMenu(plugin, ctx.player())).open(ctx.player());
            }
        });
        cmd.addSub(SubCommand.of("select").aliases("menu", "list", "gui").playerOnly()
                .executes(ctx -> new SelectMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("choose").aliases("pick", "switch").playerOnly().minArgs(1).executes(ctx -> {
            Origin o = plugin.catalog().get(ctx.arg(0));
            if (o == null) {
                msg.send(ctx.sender(), "error.unknown-origin", Placeholders.of("origin", ctx.arg(0)));
                return;
            }
            OriginActions.choose(plugin, ctx.player(), o);
        }).completes((sender, args) -> args.length == 1 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("ability").aliases("use").playerOnly().executes(ctx -> {
            OriginService.AbilityResult r = plugin.origins().useAbility(ctx.player(), ctx.size() >= 1 ? ctx.arg(0) : null);
            switch (r) {
                case NO_ORIGIN -> msg.send(ctx.sender(), "ability.no-origin", Placeholders.of("label", ctx.label()));
                case UNKNOWN -> msg.send(ctx.sender(), "ability.unknown", Placeholders.of("ability", ctx.size() >= 1 ? ctx.arg(0) : "-"));
                default -> {
                    // the service already told the player
                }
            }
        }).completes((sender, args) -> {
            if (args.length != 1 || !(sender instanceof Player p)) {
                return List.of();
            }
            Origin o = plugin.origins().origin(p.getUniqueId());
            return o == null ? List.of() : o.abilities().stream().map(Origin.Ability::id).toList();
        }));
        cmd.addSub(SubCommand.of("info").aliases("view").executes(ctx -> {
            Player target;
            if (ctx.size() == 0) {
                if (!ctx.isPlayer()) {
                    cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                    return;
                }
                target = ctx.player();
            } else {
                if (!plugin.nexus().permissions().has(ctx.sender(), OTHERS)) {
                    core.send(ctx.sender(), "general.no-permission");
                    return;
                }
                target = plugin.getServer().getPlayerExact(ctx.arg(0));
                if (target == null) {
                    core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                    return;
                }
            }
            info(plugin, ctx.sender(), target);
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, OTHERS)
                ? PlayerArgs.online(plugin, args[0]) : List.of()));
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
        cmd.addSub(SubCommand.of("server").aliases("totals").permission("nexusorigins.admin.stats").executes(ctx -> {
            CommandSender sender = ctx.sender();
            plugin.origins().repository().totals().whenComplete((rows, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (err != null) {
                    msg.send(sender, "error.database");
                    return;
                }
                msg.send(sender, "server-stats.header");
                for (var r : rows) {
                    Origin o = plugin.catalog().get(r.origin());
                    msg.send(sender, "server-stats.line", Placeholders.create().parsed("origin", o == null ? r.origin() : o.name())
                            .add("members", r.members()).add("highest", r.highest()).add("ability_uses", r.abilityUses())
                            .add("time", plugin.nexus().time().formatMillis(r.timeMillis())));
                }
            }));
        }));
        adminCommands(plugin, cmd);
        return cmd;
    }

    private static void adminCommands(NexusOrigins plugin, NexusCommand cmd) {
        var msg = plugin.messages();
        var core = plugin.nexus().coreMessages();
        cmd.addSub(SubCommand.of("set").permission("nexusorigins.admin.set").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            Origin o = plugin.catalog().get(ctx.arg(1));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            if (o == null) {
                msg.send(ctx.sender(), "error.unknown-origin", Placeholders.of("origin", ctx.arg(1)));
                return;
            }
            OriginService.ChangeResult r = plugin.origins().choose(target, o, true);
            if (r == OriginService.ChangeResult.OK || r == OriginService.ChangeResult.SAME) {
                msg.send(ctx.sender(), "admin.set", Placeholders.create().add("player", target.getName()).parsed("origin", o.name()));
                if (r == OriginService.ChangeResult.OK && !target.equals(ctx.sender())) {
                    msg.send(target, "choose.set-by-admin", Placeholders.create().parsed("origin", o.name()));
                }
                plugin.nexus().audit().record(ctx.sender(), plugin, "origin-set", target.getName(), o.id());
            } else {
                msg.send(ctx.sender(), "error.not-loaded");
            }
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> PlayerArgs.online(plugin, args[0]);
            case 2 -> plugin.catalog().ids();
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("reset").permission("nexusorigins.admin.reset").minArgs(1).executes(ctx -> {
            CommandSender sender = ctx.sender();
            PlayerArgs.resolve(plugin, plugin.nexus(), sender, ctx.arg(0), (uuid, name) ->
                    plugin.origins().reset(uuid).whenComplete((v, err) -> {
                        if (err != null) {
                            msg.send(sender, "error.database");
                            return;
                        }
                        msg.send(sender, "admin.reset", Placeholders.of("player", name));
                        plugin.nexus().audit().record(sender, plugin, "origin-reset", name, "");
                    }));
        }).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("setlevel").permission("nexusorigins.admin.level").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            Origin o = plugin.origins().origin(target.getUniqueId());
            if (o == null) {
                msg.send(ctx.sender(), "error.no-origin", Placeholders.of("player", target.getName()));
                return;
            }
            int level;
            try {
                level = Integer.parseInt(ctx.arg(1));
            } catch (NumberFormatException e) {
                level = -1;
            }
            if (level < 1 || level > o.maxLevel()) {
                msg.send(ctx.sender(), "error.bad-level", Placeholders.of("max", o.maxLevel()));
                return;
            }
            plugin.origins().setLevel(target, level);
            msg.send(ctx.sender(), "admin.level-set", Placeholders.create().add("player", target.getName())
                    .parsed("origin", o.name()).add("level", level));
            plugin.nexus().audit().record(ctx.sender(), plugin, "origin-setlevel", target.getName(), o.id() + " " + level);
        }).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("xp").permission("nexusorigins.admin.level").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            Origin o = plugin.origins().origin(target.getUniqueId());
            if (o == null) {
                msg.send(ctx.sender(), "error.no-origin", Placeholders.of("player", target.getName()));
                return;
            }
            double amount;
            try {
                amount = Double.parseDouble(ctx.arg(1));
            } catch (NumberFormatException e) {
                amount = -1;
            }
            if (!(amount > 0) || !Double.isFinite(amount)) {
                msg.send(ctx.sender(), "error.bad-number", Placeholders.of("value", ctx.arg(1)));
                return;
            }
            plugin.origins().addXp(target, o, amount);
            msg.send(ctx.sender(), "admin.xp-given", Placeholders.create().add("player", target.getName())
                    .add("amount", OriginService.format(amount)).parsed("origin", o.name())
                    .add("level", plugin.origins().data(target.getUniqueId()).level()));
            plugin.nexus().audit().record(ctx.sender(), plugin, "origin-xp", target.getName(), o.id() + " " + amount);
        }).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission(OriginEditor.PERMISSION).playerOnly().executes(ctx -> {
            if (ctx.size() >= 1) {
                String id = ctx.arg(0).toLowerCase(Locale.ROOT);
                if (!plugin.editor().exists(id)) {
                    msg.send(ctx.sender(), "error.unknown-origin", Placeholders.of("origin", ctx.arg(0)));
                    return;
                }
                new OriginEditMenu(plugin, id).open(ctx.player());
                return;
            }
            new EditorMenu(plugin, ctx.player()).open(ctx.player());
        }).completes((sender, args) -> args.length == 1 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusorigins.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "admin.reloaded", Placeholders.create().add("count", plugin.catalog().size())
                    .add("recipes", plugin.recipes().ids().size()));
        }));
    }

    private static void info(NexusOrigins plugin, CommandSender to, Player target) {
        var msg = plugin.messages();
        OriginService s = plugin.origins();
        PlayerOrigin d = s.data(target.getUniqueId());
        Origin o = s.origin(target.getUniqueId());
        if (d == null) {
            msg.send(to, "error.not-loaded");
            return;
        }
        if (o == null) {
            msg.send(to, "info.none", Placeholders.of("player", target.getName()));
            return;
        }
        PlayerOrigin.Progress p = d.current();
        msg.send(to, "info.line", s.placeholders(o, p.level).add("player", target.getName()).add("xp", OriginService.format(p.xp))
                .add("needed", p.level >= o.maxLevel() ? "-" : String.valueOf(o.xpFor(p.level))).add("percent", s.percent(o, p))
                .add("switches", d.switches));
        for (Origin.Ability a : o.abilities()) {
            long cd = s.abilityCooldown(target, a);
            msg.send(to, p.level >= a.unlockLevel() ? "info.ability" : "info.ability-locked", Placeholders.create()
                    .parsed("ability", a.name()).add("unlock_level", a.unlockLevel())
                    .add("cooldown", cd > 0 ? plugin.nexus().time().formatMillis(cd) : msg.file().getString("info.ready", "ready")));
        }
    }
}
