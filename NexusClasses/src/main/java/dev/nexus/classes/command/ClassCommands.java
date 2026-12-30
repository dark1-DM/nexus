package dev.nexus.classes.command;

import dev.nexus.classes.ClassDef;
import dev.nexus.classes.ClassService;
import dev.nexus.classes.NexusClasses;
import dev.nexus.classes.PlayerClass;
import dev.nexus.classes.menu.AbilityListMenu;
import dev.nexus.classes.menu.BalanceMenu;
import dev.nexus.classes.menu.ClassMenu;
import dev.nexus.classes.menu.PickerMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /class: menu, choose, spec, abilities, loadout, cast, info, simulate, stats, wand and admin tools. */
public final class ClassCommands {

    private ClassCommands() {
    }

    public static void registerAll(NexusClasses plugin) {
        MessageBundle msg = plugin.messages();
        ClassService svc = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "class", "class", List.of("classes"), "nexusclasses.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new ClassMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").playerOnly().executes(ctx -> new ClassMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("list").playerOnly().executes(ctx -> new PickerMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("choose").permission("nexusclasses.choose").playerOnly().minArgs(1).executes(ctx -> {
            ClassDef def = svc.catalog().get(ctx.arg(0));
            report(plugin, ctx.player(), svc.choose(ctx.player(), ctx.arg(0), false), def == null ? ctx.arg(0) : def.name());
        }).completes((s, a) -> a.length == 1 ? classIds(svc, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("spec").permission("nexusclasses.use").playerOnly().minArgs(1).executes(ctx -> {
            report(plugin, ctx.player(), svc.chooseSpec(ctx.player(), ctx.arg(0), false), ctx.arg(0));
        }).completes((s, a) -> {
            if (a.length == 1 && s instanceof Player p && svc.classOf(p.getUniqueId()) != null) {
                return svc.classOf(p.getUniqueId()).specs().keySet().stream().filter(k -> k.startsWith(a[0].toLowerCase(Locale.ROOT))).toList();
            }
            return List.of();
        }));
        cmd.addSub(SubCommand.of("abilities").playerOnly().executes(ctx -> new AbilityListMenu(plugin, -1).open(ctx.player())));
        cmd.addSub(SubCommand.of("loadout").playerOnly().minArgs(2).executes(ctx -> {
            int slot = ctx.intArg(0, 1, 5).orElse(0) - 1;
            reportResult(plugin, ctx.player(), svc.assign(ctx.player(), slot, ctx.arg(1)), ctx.arg(1));
        }).completes((s, a) -> {
            if (a.length == 2 && s instanceof Player p) {
                return svc.abilitiesOf(p.getUniqueId()).stream().map(ClassDef.AbilityDef::id).filter(k -> k.startsWith(a[1].toLowerCase(Locale.ROOT))).toList();
            }
            return List.of();
        }));
        cmd.addSub(SubCommand.of("cast").playerOnly().executes(ctx -> {
            int slot = ctx.args().length == 0 ? svc.selected(ctx.player().getUniqueId()) : ctx.intArg(0, 1, 5).orElse(1) - 1;
            plugin.listener().report(ctx.player(), svc.cast(ctx.player(), slot));
        }));
        cmd.addSub(SubCommand.of("slot").playerOnly().minArgs(1).executes(ctx -> {
            svc.select(ctx.player(), ctx.intArg(0, 1, 5).orElse(1) - 1);
            ctx.reply("slot-selected", Placeholders.create().add("slot", svc.selected(ctx.player().getUniqueId()) + 1)
                    .parsed("ability", nameOf(svc.inSlot(ctx.player().getUniqueId(), svc.selected(ctx.player().getUniqueId())))));
        }));
        cmd.addSub(SubCommand.of("wand").playerOnly().executes(ctx -> {
            ctx.player().getInventory().addItem(plugin.listener().wand());
            ctx.reply("wand-given");
        }));
        cmd.addSub(SubCommand.of("info").executes(ctx -> {
            if (!ctx.isPlayer()) {
                return;
            }
            Player p = ctx.player();
            if (svc.classOf(p.getUniqueId()) == null) {
                ctx.reply("cast.no_class");
                return;
            }
            msg.send(p, "info", svc.placeholders(p));
        }));
        cmd.addSub(SubCommand.of("simulate").permission("nexusclasses.admin.stats").minArgs(2).executes(ctx -> {
            ClassDef def = svc.catalog().get(ctx.arg(0));
            if (def == null) {
                ctx.reply("error.unknown-class", Placeholders.of("class", ctx.arg(0)));
                return;
            }
            int level = ctx.intArg(1, 1, def.maxLevel()).orElse(1);
            for (String line : svc.simulate(def, level)) {
                ctx.sender().sendMessage(net.kyori.adventure.text.Component.text(line));
            }
        }).completes((s, a) -> a.length == 1 ? classIds(svc, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("stats").permission("nexusclasses.admin.stats").playerOnly().executes(ctx -> new BalanceMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("set").permission("nexusclasses.admin.players").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            ClassDef def = svc.catalog().get(ctx.arg(1));
            if (target == null || def == null) {
                ctx.reply("error.unknown-class", Placeholders.of("class", ctx.arg(1)));
                return;
            }
            ctx.reply(svc.choose(target, def.id(), true) == ClassService.Result.OK ? "done.set" : "error.failed", Placeholders.create().add("player", target.getName()).parsed("class", def.name()));
        }).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : a.length == 2 ? classIds(svc, a[1]) : List.of()));
        cmd.addSub(SubCommand.of("reset").permission("nexusclasses.admin.players").minArgs(1).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            svc.reset(target.getUniqueId());
            ctx.reply("done.reset", Placeholders.of("player", target.getName()));
        }).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("xp").permission("nexusclasses.admin.players").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            svc.addXp(target, ctx.doubleArg(1, 0, 1_000_000).orElse(0));
            ctx.reply("done.xp", Placeholders.of("player", target.getName()));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusclasses.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static String nameOf(ClassDef.AbilityDef a) {
        return a == null ? "-" : a.name();
    }

    private static List<String> classIds(ClassService svc, String typed) {
        return svc.catalog().all().stream().map(ClassDef::id).filter(i -> i.startsWith(typed.toLowerCase(Locale.ROOT))).toList();
    }

    /** Tells the player what a choose or spec call did. */
    public static void report(NexusClasses plugin, Player p, ClassService.Result r, String what) {
        reportResult(plugin, p, r, what);
        if (r == ClassService.Result.OK) {
            plugin.nexus().sounds().play(p, "success");
        }
    }

    public static void reportResult(NexusClasses plugin, Player p, ClassService.Result r, String what) {
        Placeholders ph = Placeholders.create().parsed("class", what).parsed("spec", what).parsed("ability", what)
                .add("hours", plugin.service().settings().switchCooldownHours()).add("level", 0);
        PlayerClass d = plugin.service().data(p.getUniqueId());
        ClassDef def = plugin.service().classOf(p.getUniqueId());
        if (def != null) {
            ph.add("spec_level", def.specLevel());
        }
        plugin.messages().send(p, "result." + r.name().toLowerCase(Locale.ROOT), ph);
        if (r != ClassService.Result.OK) {
            plugin.nexus().sounds().play(p, "error");
        }
    }
}
