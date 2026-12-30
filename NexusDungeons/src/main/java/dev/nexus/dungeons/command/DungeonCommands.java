package dev.nexus.dungeons.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.dungeons.DungeonDefinition;
import dev.nexus.dungeons.DungeonRun;
import dev.nexus.dungeons.DungeonService;
import dev.nexus.dungeons.NexusDungeons;
import dev.nexus.dungeons.menu.DungeonListMenu;
import dev.nexus.dungeons.menu.ReadyMenu;
import dev.nexus.dungeons.menu.RecordsMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** /dungeon: list, create, ready, unready, cancel, leave, revive, info, records, keys and the admin commands. */
public final class DungeonCommands {

    private DungeonCommands() {
    }

    public static void registerAll(NexusDungeons plugin) {
        MessageBundle msg = plugin.messages();
        DungeonService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "dungeon", "dungeon", List.of("dungeons", "dg"), "nexusdungeons.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                msg.send(ctx.sender(), "help");
                return;
            }
            var check = s.checkOf(ctx.player().getUniqueId());
            if (check.isPresent()) {
                ReadyMenu.open(plugin, ctx.player());
            } else {
                new DungeonListMenu(plugin).open(ctx.player());
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> {
            msg.send(ctx.sender(), "help");
            if (ctx.sender().hasPermission("nexusdungeons.admin")) {
                msg.send(ctx.sender(), "help-admin");
            }
        }));
        cmd.addSub(SubCommand.of("create").playerOnly().minArgs(1).executes(ctx -> {
            String diff = ctx.size() > 1 ? ctx.arg(1) : null;
            var def = s.definition(ctx.arg(0));
            if (def.isPresent() && diff == null) {
                diff = def.get().defaultDifficulty();
            }
            create(plugin, ctx.player(), ctx.arg(0), diff);
        }).completes((sender, a) -> {
            if (a.length == 1) {
                return new ArrayList<>(s.definitions().keySet());
            }
            return a.length == 2 ? s.definition(a[0]).map(d -> new ArrayList<>(d.difficulties().keySet())).orElse(new ArrayList<>()) : List.of();
        }));
        cmd.addSub(SubCommand.of("ready").playerOnly().executes(ctx -> s.ready(ctx.player(), true)));
        cmd.addSub(SubCommand.of("unready").playerOnly().executes(ctx -> s.ready(ctx.player(), false)));
        cmd.addSub(SubCommand.of("cancel").playerOnly().executes(ctx -> {
            if (!s.cancelCheck(ctx.player())) {
                ctx.reply("ready.none");
            }
        }));
        cmd.addSub(SubCommand.of("leave").playerOnly().executes(ctx -> {
            if (!s.leave(ctx.player())) {
                ctx.reply("not-in-run");
            }
        }));
        cmd.addSub(SubCommand.of("revive").playerOnly().minArgs(1).executes(ctx -> {
            DungeonService.ReviveResult r = s.revive(ctx.player(), Bukkit.getPlayerExact(ctx.arg(0)));
            ctx.reply("death.revive." + r.name());
        }).completes((sender, a) -> a.length == 1 ? Bukkit.getOnlinePlayers().stream().map(Player::getName).collect(Collectors.toList()) : List.of()));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            var def = s.definition(ctx.arg(0));
            if (def.isEmpty()) {
                ctx.reply("no-such-dungeon");
                return;
            }
            DungeonDefinition d = def.get();
            ctx.reply("info.head", Placeholders.create().parsed("dungeon", d.display()).add("min", d.minParty()).add("max", d.maxParty()).add("keys", d.keys())
                    .add("limit", d.timeLimitMinutes() == 0 ? "none" : d.timeLimitMinutes() + " min"));
            ctx.reply("info.lockout", Placeholders.of("lockout", d.lockout().type() == DungeonDefinition.LockoutType.NONE ? "none"
                    : d.lockout().clears() + " clear(s) " + d.lockout().type().name().toLowerCase(Locale.ROOT)));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("records").playerOnly().minArgs(1).executes(ctx -> {
            var def = s.definition(ctx.arg(0));
            if (def.isEmpty()) {
                ctx.reply("no-such-dungeon");
                return;
            }
            String diff = ctx.size() > 1 ? ctx.arg(1) : def.get().defaultDifficulty();
            if (def.get().difficulty(diff) == null) {
                ctx.reply("no-such-difficulty");
                return;
            }
            RecordsMenu.open(plugin, ctx.player(), def.get(), def.get().difficulty(diff), null);
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("keys").playerOnly().executes(ctx -> {
            for (DungeonDefinition d : s.definitions().values()) {
                if (ctx.size() == 0 || d.id().equalsIgnoreCase(ctx.arg(0))) {
                    ctx.reply("keys.line", Placeholders.create().parsed("dungeon", d.display()).add("keys", s.keys(ctx.player().getUniqueId(), d.id())));
                }
            }
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));

        cmd.addSub(SubCommand.of("key").permission("nexusdungeons.admin.give").minArgs(4).executes(ctx -> {
            Player target = Bukkit.getPlayerExact(ctx.arg(1));
            var def = s.definition(ctx.arg(2));
            var amount = ctx.intArg(3, 1, 10000);
            if (target == null) {
                ctx.reply("player-not-found");
                return;
            }
            if (def.isEmpty()) {
                ctx.reply("no-such-dungeon");
                return;
            }
            if (amount.isEmpty()) {
                ctx.reply("help");
                return;
            }
            boolean give = ctx.arg(0).equalsIgnoreCase("give");
            if (give) {
                s.grantKeys(target.getUniqueId(), def.get().id(), amount.getAsInt());
            } else {
                try {
                    s.store().takeKeys(target.getUniqueId(), def.get().id(), amount.getAsInt());
                } catch (SQLException e) {
                    plugin.getLogger().warning("Could not take keys: " + e.getMessage());
                }
            }
            ctx.reply("keys.changed", Placeholders.create().add("player", target.getName()).parsed("dungeon", def.get().display())
                    .add("keys", s.keys(target.getUniqueId(), def.get().id())));
        }).completes((sender, a) -> switch (a.length) {
            case 1 -> List.of("give", "take");
            case 2 -> Bukkit.getOnlinePlayers().stream().map(Player::getName).collect(Collectors.toList());
            case 3 -> new ArrayList<>(s.definitions().keySet());
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("shard").permission("nexusdungeons.admin.give").minArgs(1).executes(ctx -> {
            Player target = Bukkit.getPlayerExact(ctx.arg(0));
            if (target == null) {
                ctx.reply("player-not-found");
                return;
            }
            int amount = ctx.size() > 1 ? ctx.intArg(1, 1, 64).orElse(1) : 1;
            target.getInventory().addItem(s.reviveItem(amount)).values().forEach(left -> target.getWorld().dropItem(target.getLocation(), left));
            ctx.reply("shard", Placeholders.of("player", target.getName(), "amount", amount));
        }).completes((sender, a) -> a.length == 1 ? Bukkit.getOnlinePlayers().stream().map(Player::getName).collect(Collectors.toList()) : List.of()));
        cmd.addSub(SubCommand.of("runs").permission("nexusdungeons.admin.runs").executes(ctx -> {
            if (s.runs().isEmpty()) {
                ctx.reply("runs.none");
            }
            for (DungeonRun r : s.runs()) {
                ctx.reply("runs.line", Placeholders.create().add("id", r.id().substring(0, 8)).parsed("dungeon", r.definition().display()).add("phase", r.phase().name())
                        .add("room", Math.min(r.currentRoom() + 1, Math.max(1, r.rooms().size()))).add("total", r.rooms().size())
                        .add("players", r.members().values().stream().filter(m -> !m.left()).map(DungeonRun.Member::name).collect(Collectors.joining(", "))));
            }
        }));
        cmd.addSub(SubCommand.of("goto").permission("nexusdungeons.admin.runs").playerOnly().minArgs(1).executes(ctx -> {
            var n = ctx.intArg(0, 1, 64);
            ctx.reply(n.isPresent() && s.gotoRoom(ctx.player(), n.getAsInt()) ? "goto.ok" : "goto.none");
        }));
        cmd.addSub(SubCommand.of("abort").permission("nexusdungeons.admin.runs").minArgs(1).executes(ctx -> {
            String wanted = ctx.arg(0);
            String id = s.runs().stream().map(DungeonRun::id).filter(i -> i.startsWith(wanted)).findFirst().orElse(wanted);
            ctx.reply(s.abortRun(id) ? "abort.ok" : "abort.none");
        }).completes((sender, a) -> a.length == 1 ? s.runs().stream().map(r -> r.id().substring(0, 8)).collect(Collectors.toList()) : List.of()));
        cmd.addSub(SubCommand.of("check").permission("nexusdungeons.admin.check").minArgs(1).executes(ctx -> {
            var def = s.definition(ctx.arg(0));
            if (def.isEmpty()) {
                ctx.reply("no-such-dungeon");
                return;
            }
            List<String> problems = s.problems(def.get());
            if (problems.isEmpty()) {
                ctx.reply("check.ok");
            }
            problems.forEach(p -> ctx.reply("check.problem", Placeholders.of("problem", p)));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusdungeons.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded", Placeholders.of("count", s.definitions().size()));
            plugin.problems().forEach(p -> ctx.reply("reload-problems", Placeholders.of("problem", p)));
        }));
        plugin.nexus().commands().register(cmd);
    }

    /** Opens a lobby and, when a party must confirm, the ready menu. */
    public static void create(NexusDungeons plugin, Player player, String dungeon, String difficulty) {
        MessageBundle msg = plugin.messages();
        DungeonService.StartResult r = plugin.service().create(player, dungeon, difficulty);
        if (!r.ok()) {
            msg.send(player, "create." + r.status().name(), Placeholders.of("detail", r.detail()));
            return;
        }
        if (plugin.service().checkOf(player.getUniqueId()).isPresent()) {
            ReadyMenu.open(plugin, player);
        }
    }

}
