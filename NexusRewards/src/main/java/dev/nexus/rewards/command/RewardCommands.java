package dev.nexus.rewards.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.PlayerRewards;
import dev.nexus.rewards.RewardConfig;
import dev.nexus.rewards.RewardResult;
import dev.nexus.rewards.RewardKind;
import dev.nexus.rewards.menu.ChecklistMenu;
import dev.nexus.rewards.menu.HistoryMenu;
import dev.nexus.rewards.menu.RewardListMenu;
import dev.nexus.rewards.menu.RewardsMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Registers /rewards (aliases /daily, /reward). Name and aliases come from config.yml. */
public final class RewardCommands {

    private RewardCommands() {
    }

    public static void registerAll(NexusRewards plugin) {
        plugin.nexus().commands().register(rewards(plugin));
    }

    static NexusCommand rewards(NexusRewards plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "rewards", "rewards",
                List.of("daily", "reward"), "nexusrewards.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                if (plugin.settingsFile().getBoolean("checklist.default-menu", true)) {
                    new ChecklistMenu(plugin, ctx.player()).open(ctx.player());
                } else {
                    new RewardsMenu(plugin, ctx.player()).open(ctx.player());
                }
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui", "calendar").playerOnly()
                .executes(ctx -> new RewardsMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("today").aliases("checklist", "todo").playerOnly()
                .executes(ctx -> new ChecklistMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("claimall").aliases("all").playerOnly()
                .executes(ctx -> plugin.checklist().claimAll(ctx.player())));
        cmd.addSub(SubCommand.of("claim").playerOnly().executes(ctx -> claimDaily(plugin, ctx.player())));
        for (RewardKind kind : RewardKind.values()) {
            cmd.addSub(SubCommand.of(kind.id()).playerOnly()
                    .executes(ctx -> new RewardListMenu(plugin, ctx.player(), kind).open(ctx.player())));
        }
        cmd.addSub(SubCommand.of("history").playerOnly().executes(ctx -> {
            if (ctx.size() == 0) {
                new HistoryMenu(plugin, ctx.player(), ctx.player().getUniqueId(), ctx.player().getName()).open(ctx.player());
                return;
            }
            if (!plugin.nexus().permissions().has(ctx.sender(), "nexusrewards.admin.others")) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> {
                if (ctx.player().isOnline()) {
                    new HistoryMenu(plugin, ctx.player(), uuid, name).open(ctx.player());
                }
            });
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, "nexusrewards.admin.others")
                ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("streak").executes(ctx -> {
            Player target = ctx.size() >= 1 ? plugin.getServer().getPlayerExact(ctx.arg(0)) : ctx.isPlayer() ? ctx.player() : null;
            if (ctx.size() >= 1 && !plugin.nexus().permissions().has(ctx.sender(), "nexusrewards.admin.others")) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-found",
                        Placeholders.of("player", ctx.arg(0, "?")));
                return;
            }
            PlayerRewards d = plugin.rewards().data(target.getUniqueId());
            if (d == null) {
                plugin.messages().send(ctx.sender(), "error.not-loaded");
                return;
            }
            plugin.messages().send(ctx.sender(), "streak", Placeholders.create().add("player", target.getName())
                    .add("streak", plugin.rewards().currentStreak(d)).add("best", d.best()).add("total", d.total())
                    .add("next", plugin.nexus().time().formatMillis(plugin.rewards().untilNextDaily(d))));
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, "nexusrewards.admin.others")
                ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("reset").permission("nexusrewards.admin.reset").minArgs(1).executes(ctx ->
                withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> plugin.rewards().reset(uuid).thenRun(() ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> {
                            plugin.nexus().audit().record(ctx.sender(), plugin, "rewards-reset", name, "");
                            plugin.messages().send(ctx.sender(), "admin.reset", Placeholders.of("player", name));
                        }))))
                .completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("setstreak").permission("nexusrewards.admin.reset").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            var n = ctx.intArg(1, 0, 100_000);
            if (target == null || plugin.rewards().data(target.getUniqueId()) == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            if (n.isEmpty()) {
                return;
            }
            plugin.rewards().setStreak(target.getUniqueId(), n.getAsInt());
            plugin.nexus().audit().record(ctx.sender(), plugin, "rewards-setstreak", target.getName(), String.valueOf(n.getAsInt()));
            plugin.messages().send(ctx.sender(), "admin.streak-set", Placeholders.of("player", target.getName(), "streak", n.getAsInt()));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusrewards.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded");
        }));
        return cmd;
    }

    public static void claimDaily(NexusRewards plugin, Player player) {
        RewardResult r = plugin.rewards().claimDaily(player);
        PlayerRewards d = plugin.rewards().data(player.getUniqueId());
        Placeholders ph = Placeholders.create();
        if (d != null) {
            ph.add("streak", d.streak()).add("next", plugin.nexus().time().formatMillis(plugin.rewards().untilNextDaily(d)));
            if (r == RewardResult.CLAIMED) {
                RewardConfig.Entry day = plugin.rewardConfig().days().get(plugin.rewards().dayFor(d.streak()) - 1);
                ph.parsed("reward", day.name()).add("day", day.amount());
            }
        }
        if (!ph.has("reward")) {
            ph.add("reward", "").add("day", "");
        }
        ph.add("minutes", plugin.rewards().minutesUntilClaims(player));
        String key = r == RewardResult.CLAIMED ? "daily.claimed"
                : r == RewardResult.ALREADY_CLAIMED ? "daily.already-claimed" : r.messageKey();
        plugin.messages().send(player, key, ph);
        sound(plugin, player, r);
    }

    public static void report(NexusRewards plugin, Player player, RewardResult r, RewardConfig.Entry e) {
        Placeholders ph = Placeholders.create();
        if (e != null) {
            ph.parsed("reward", e.name());
        }
        ph.add("minutes", plugin.rewards().minutesUntilClaims(player));
        plugin.messages().send(player, r == RewardResult.CLAIMED ? "reward.claimed" : r.messageKey(), ph);
        sound(plugin, player, r);
    }

    private static void sound(NexusRewards plugin, Player player, RewardResult r) {
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString(
                r == RewardResult.CLAIMED ? "sounds.claim" : "sounds.error", r == RewardResult.CLAIMED ? "success" : "error"));
    }

    static void withPlayer(NexusRewards plugin, CommandSender sender, String name, BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            return;
        }
        plugin.nexus().players().lookup(name).thenAccept(found -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (found.isEmpty()) {
                plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            } else {
                action.accept(found.get().uuid(), found.get().name());
            }
        }));
    }

    private static List<String> online(NexusRewards plugin) {
        List<String> out = new ArrayList<>();
        plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }
}
