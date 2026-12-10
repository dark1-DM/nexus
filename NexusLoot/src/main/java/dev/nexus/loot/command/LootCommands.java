package dev.nexus.loot.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.loot.LootContext;
import dev.nexus.loot.LootService;
import dev.nexus.loot.NexusLoot;
import dev.nexus.loot.menu.PreviewMenu;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Registers /loot. */
public final class LootCommands {

    private LootCommands() {
    }

    public static void registerAll(NexusLoot plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    static NexusCommand build(NexusLoot plugin) {
        MessageBundle msg = plugin.messages();
        LootService loot = plugin.loot();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "loot", "loot", List.of("nloot"),
                "nexusloot.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new PreviewMenu(plugin, null).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx ->
                msg.send(ctx.sender(), "info.list", Placeholders.of("tables", String.join(", ", loot.tableIds())))));
        cmd.addSub(SubCommand.of("preview").aliases("rates").playerOnly().minArgs(1).executes(ctx -> {
            if (loot.table(ctx.arg(0)) == null) {
                msg.send(ctx.sender(), "error.unknown-table", Placeholders.of("table", ctx.arg(0)));
                return;
            }
            new PreviewMenu(plugin, ctx.arg(0)).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? loot.tableIds() : List.of()));
        cmd.addSub(SubCommand.of("give").permission("nexusloot.give").minArgs(2).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> {
                    Player target = Bukkit.getPlayer(uuid);
                    if (target == null) {
                        msg.send(ctx.sender(), "error.offline", Placeholders.of("player", name));
                        return;
                    }
                    if (loot.table(ctx.arg(1)) == null) {
                        msg.send(ctx.sender(), "error.unknown-table", Placeholders.of("table", ctx.arg(1)));
                        return;
                    }
                    var result = loot.roll(ctx.arg(1), loot.context(target));
                    loot.give(target, result);
                    plugin.nexus().audit().record(ctx.sender(), plugin, "loot.give", name, ctx.arg(1));
                    msg.send(ctx.sender(), "info.given", Placeholders.of("player", name, "table", ctx.arg(1), "entries", String.join(", ", result.entries())));
                })).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : a.length == 2 ? loot.tableIds() : List.of()));
        cmd.addSub(SubCommand.of("simulate").permission("nexusloot.simulate").minArgs(1).executes(ctx -> {
            String id = ctx.arg(0);
            if (loot.table(id) == null) {
                msg.send(ctx.sender(), "error.unknown-table", Placeholders.of("table", id));
                return;
            }
            int n = parse(ctx.arg(1, "10000"), 10000);
            double luck = parseD(ctx.arg(2, "0"), 0);
            LootContext base = ctx.sender() instanceof Player p ? loot.context(p).withLuck(luck) : LootContext.plain("world", luck);
            Map<String, Integer> counts = loot.simulate(id, base, n);
            int rolls = Math.min(n, loot.settings().simulateMax());
            msg.send(ctx.sender(), "info.simulate-header", Placeholders.of("table", id, "n", rolls, "luck", luck));
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
            sorted.sort((a, b) -> b.getValue() - a.getValue());
            for (Map.Entry<String, Integer> e : sorted) {
                msg.send(ctx.sender(), "info.simulate-line", Placeholders.create().add("entry", e.getKey()).add("count", e.getValue())
                        .add("percent", String.format(Locale.ROOT, "%.2f", e.getValue() * 100.0 / rolls)));
            }
        }).completes((s, a) -> a.length == 1 ? loot.tableIds() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusloot.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded", Placeholders.of("count", loot.tableIds().size()));
        }));
        return cmd;
    }

    private static int parse(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseD(String s, double fallback) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
