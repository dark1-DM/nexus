package dev.nexus.fishing.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.fishing.BaitDef;
import dev.nexus.fishing.FishService;
import dev.nexus.fishing.FishStore;
import dev.nexus.fishing.NexusFishing;
import dev.nexus.fishing.Tournament;
import dev.nexus.fishing.menu.LogMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /fishing: log, records, bait, tournament, sell, give, reload. */
public final class FishCommands {

    private FishCommands() {
    }

    public static void registerAll(NexusFishing plugin) {
        MessageBundle msg = plugin.messages();
        FishService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "fishing", "fishing", List.of("fish"), "nexusfishing.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                openLog(plugin, ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("log").playerOnly().executes(ctx -> openLog(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("records").playerOnly().executes(ctx -> s.store().log(ctx.player().getUniqueId()).thenAccept(log -> Bukkit.getScheduler().runTask(plugin, () -> {
            Player p = ctx.player();
            if (log.isEmpty()) {
                msg.send(p, "records.none");
            }
            for (FishStore.Entry e : log.values()) {
                var d = s.fish().get(e.fish());
                msg.send(p, "records.line", Placeholders.create().add("name", d == null ? e.fish() : d.name()).add("count", e.count()).add("size", e.size()).add("weight", e.weight()));
            }
        }))));
        cmd.addSub(SubCommand.of("bait").executes(ctx -> {
            for (BaitDef b : s.baits().values()) {
                ctx.reply("bait.line", Placeholders.create().add("name", b.name()).add("luck", b.luck()).add("text", b.description()));
            }
        }));
        cmd.addSub(SubCommand.of("sell").playerOnly().executes(ctx -> sell(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("tournament").executes(ctx -> {
            Tournament t = s.tournament();
            if (t == null) {
                ctx.reply("tournament.none");
                return;
            }
            long left = Math.max(0, (t.endsAt - System.currentTimeMillis()) / 1000);
            ctx.reply("tournament.status", Placeholders.create().add("scoring", t.scoring.name().toLowerCase(Locale.ROOT)).add("seconds", left));
            int rank = 1;
            for (var e : t.standings()) {
                if (rank > 5) {
                    break;
                }
                String name = String.valueOf(Bukkit.getOfflinePlayer(e.getKey()).getName());
                ctx.reply("tournament.line", Placeholders.create().add("rank", rank++).add("player", name).add("score", Math.round(e.getValue().value * 100) / 100.0).add("catches", e.getValue().catches));
            }
        }).completes((sender, a) -> a.length == 1 ? List.of("start", "stop") : List.of()));
        cmd.addSub(SubCommand.of("start").permission("nexusfishing.admin.tournament").minArgs(1).executes(ctx -> {
            Tournament.Scoring sc = Tournament.Scoring.parse(ctx.arg(0));
            if (sc == null) {
                ctx.reply("tournament.bad-scoring");
                return;
            }
            int minutes = ctx.intArg(1, 1, 1440).orElse(s.settings().minutesDefault());
            try {
                if (s.startTournament(sc, minutes) == null) {
                    ctx.reply("tournament.running");
                }
            } catch (SQLException e) {
                ctx.reply("error");
            }
        }).completes((sender, a) -> a.length == 1 ? List.of("count", "weight", "biggest", "points") : List.of()));
        cmd.addSub(SubCommand.of("stop").permission("nexusfishing.admin.tournament").executes(ctx -> ctx.reply(s.endTournament() ? "tournament.stopped" : "tournament.none")));
        cmd.addSub(SubCommand.of("give").permission("nexusfishing.admin.give").minArgs(3).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            String id = ctx.arg(2).toLowerCase(Locale.ROOT);
            int amount = ctx.intArg(3, 1, 64).orElse(1);
            ItemStack item = null;
            if (ctx.arg(1).equalsIgnoreCase("bait") && s.baits().get(id) != null) {
                item = s.baitItem(s.baits().get(id), amount);
            } else if (ctx.arg(1).equalsIgnoreCase("fish") && s.fish().get(id) != null && !s.fish().get(id).special()) {
                var d = s.fish().get(id);
                double size = s.rollSize(d);
                item = s.fishItem(d, size, s.weightFor(d, size), target.getUniqueId());
            }
            if (item == null) {
                ctx.reply("give.unknown");
                return;
            }
            target.getInventory().addItem(item).values().forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
            ctx.reply("give.ok", Placeholders.of("player", target.getName()));
        }).completes((sender, a) -> a.length == 2 ? List.of("bait", "fish") : a.length == 3 ? (a[1].equalsIgnoreCase("bait") ? List.copyOf(s.baits().keySet()) : List.copyOf(s.fish().keySet())) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusfishing.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void openLog(NexusFishing plugin, Player p) {
        UUID id = p.getUniqueId();
        plugin.service().store().log(id).thenAccept(log -> Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(id);
            if (online != null) {
                new LogMenu(plugin, log).open(online);
            }
        }));
    }

    private static void sell(NexusFishing plugin, Player p) {
        FishService s = plugin.service();
        var eco = plugin.nexus().economy();
        if (!eco.isAvailable()) {
            plugin.messages().send(p, "sell.no-economy");
            return;
        }
        double total = 0;
        int count = 0;
        var inv = p.getInventory();
        ItemStack[] contents = inv.getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && s.fishOf(it) != null && s.fish().get(s.fishOf(it)) != null) {
                total += s.valueOf(it) * it.getAmount();
                count += it.getAmount();
            }
        }
        if (count == 0 || total <= 0) {
            plugin.messages().send(p, "sell.nothing");
            return;
        }
        List<Integer> slots = new java.util.ArrayList<>();
        List<ItemStack> taken = new java.util.ArrayList<>();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && s.fishOf(it) != null && s.fish().get(s.fishOf(it)) != null) {
                slots.add(i);
                taken.add(it);
                inv.setItem(i, null);
            }
        }
        var result = eco.deposit(p, total);
        if (!result.success()) {
            for (int k = 0; k < slots.size(); k++) {
                inv.setItem(slots.get(k), taken.get(k));
            }
            plugin.messages().send(p, "sell.failed");
            return;
        }
        plugin.messages().send(p, "sell.done", Placeholders.of("count", count, "money", eco.format(total)));
    }
}
