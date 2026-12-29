package dev.nexus.bosses.command;

import dev.nexus.bosses.BossDefinition;
import dev.nexus.bosses.BossFight;
import dev.nexus.bosses.BossService;
import dev.nexus.bosses.BossStore;
import dev.nexus.bosses.NexusBosses;
import dev.nexus.bosses.menu.BossListMenu;
import dev.nexus.bosses.menu.BossRankMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/** /boss: overview, list, info, rank, spawn, schedule, setspawn, kill, reload. */
public final class BossCommands {

    private BossCommands() {
    }

    public static void registerAll(NexusBosses plugin) {
        MessageBundle msg = plugin.messages();
        BossService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "boss", "boss", List.of("bosses"), "nexusbosses.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new BossListMenu(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            if (s.definitions().isEmpty()) {
                ctx.reply("list.none");
            }
            for (BossDefinition d : s.definitions().values()) {
                ctx.sender().sendMessage(statusLine(plugin, d));
            }
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            var def = s.definition(ctx.arg(0));
            if (def.isEmpty()) {
                ctx.reply("no-such-boss");
                return;
            }
            int kills = 0;
            try {
                kills = s.store().killCount(def.get().id());
            } catch (java.sql.SQLException e) {
                plugin.getLogger().warning("Could not count kills: " + e.getMessage());
            }
            ctx.sender().sendMessage(statusLine(plugin, def.get()));
            ctx.reply("info.line", Placeholders.create().parsed("boss", def.get().display()).add("arena", Math.round(def.get().arena()))
                    .add("phases", def.get().phases().size()).add("kills", kills));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("rank").playerOnly().executes(ctx -> {
            String id = ctx.size() > 0 ? ctx.arg(0).toLowerCase() : s.fights().stream().map(f -> f.definition().id()).findFirst().orElse("");
            var def = s.definition(id);
            if (def.isEmpty()) {
                ctx.reply(id.isEmpty() ? "nothing-to-rank" : "no-such-boss");
                return;
            }
            BossRankMenu.open(plugin, ctx.player(), def.get(), null);
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("spawn").permission("nexusbosses.spawn").playerOnly().minArgs(1).executes(ctx -> {
            BossService.SpawnResult r = s.spawn(ctx.arg(0), ctx.player().getLocation());
            var def = s.definition(ctx.arg(0));
            ctx.reply("spawn." + switch (r.status()) {
                case OK -> "ok";
                case UNKNOWN -> "unknown";
                case ALREADY_ALIVE -> "already";
                case LIMIT -> "limit";
                default -> "refused";
            }, Placeholders.create().parsed("boss", def.map(BossDefinition::display).orElse(ctx.arg(0))));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("schedule").permission("nexusbosses.spawn").minArgs(2).executes(ctx -> {
            var minutes = ctx.intArg(1, 0, 100000);
            if (minutes.isEmpty()) {
                ctx.reply("help");
                return;
            }
            ctx.reply(s.schedule(ctx.arg(0), minutes.getAsInt()) ? "schedule.ok" : "schedule.cannot", Placeholders.of("minutes", minutes.getAsInt()));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("setspawn").permission("nexusbosses.spawn").playerOnly().minArgs(1).executes(ctx -> {
            var def = s.definition(ctx.arg(0));
            if (def.isEmpty()) {
                ctx.reply("no-such-boss");
                return;
            }
            s.setSpawnPoint(def.get().id(), ctx.player().getLocation());
            ctx.reply("setspawn", Placeholders.create().parsed("boss", def.get().display()));
        }).completes((sender, a) -> a.length == 1 ? new ArrayList<>(s.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("kill").permission("nexusbosses.admin.kill").minArgs(1).executes(ctx -> ctx.reply(s.cancel(ctx.arg(0).toLowerCase(), 5) ? "kill.ok" : "kill.none"))
                .completes((sender, a) -> a.length == 1 ? s.fights().stream().map(BossFight::key).toList() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusbosses.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded", Placeholders.of("count", s.definitions().size()));
            plugin.problems().forEach(p -> ctx.reply("reload-problems", Placeholders.of("problem", p)));
        }));
        plugin.nexus().commands().register(cmd);
    }

    /** One line about a boss: alive and how healthy, waiting and when it returns, or without a spawn point. */
    public static net.kyori.adventure.text.Component statusLine(NexusBosses plugin, BossDefinition d) {
        BossService s = plugin.service();
        MessageBundle msg = plugin.messages();
        Placeholders ph = Placeholders.create().parsed("boss", d.display());
        var fight = s.fight(d.id());
        if (fight.isPresent()) {
            Entity e = org.bukkit.Bukkit.getEntity(fight.get().entity());
            long pct = e instanceof LivingEntity le ? Math.round(le.getHealth() / le.getAttribute(Attribute.MAX_HEALTH).getValue() * 100) : 0;
            return msg.get("list.alive", ph.add("health", pct).add("phase", fight.get().phaseName()));
        }
        var state = s.state(d.id());
        if (state.isPresent() && BossStore.State.WAITING.equals(state.get().status())) {
            long left = state.get().nextSpawn() - System.currentTimeMillis();
            return msg.get("list.waiting", ph.add("eta", state.get().nextSpawn() == Long.MAX_VALUE ? "never" : plugin.nexus().time().formatMillis(Math.max(0, left))));
        }
        return msg.get(d.spawn().world().isBlank() && state.isEmpty() ? "list.instance" : "list.idle", ph);
    }
}
