package dev.nexus.crates.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import dev.nexus.crates.NexusCrates;
import dev.nexus.crates.menu.CratesMenu;
import dev.nexus.crates.menu.PreviewMenu;
import dev.nexus.crates.menu.StatsMenu;
import dev.nexus.crates.menu.editor.CrateEditorMenu;
import dev.nexus.crates.menu.editor.CrateListEditorMenu;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;

/** Registers /crate. Name and aliases come from config.yml. */
public final class CrateCommands {

    private CrateCommands() {
    }

    public static void registerAll(NexusCrates plugin) {
        plugin.nexus().commands().register(crate(plugin));
    }

    static NexusCommand crate(NexusCrates plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "crate", "crate",
                List.of("crates", "ncrate"), "nexuscrates.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new CratesMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly()
                .executes(ctx -> new CratesMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("open").playerOnly().minArgs(1).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
            if (crate != null) {
                plugin.openFromMenu(ctx.player(), crate);
            }
        }).completes(crateNames(plugin)));
        cmd.addSub(SubCommand.of("openmany").aliases("massopen", "openall").permission("nexuscrates.massopen")
                .playerOnly().minArgs(1).executes(ctx -> {
                    Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
                    if (crate == null) {
                        return;
                    }
                    int amount = Integer.MAX_VALUE;
                    if (ctx.size() >= 2 && !ctx.arg(1).equalsIgnoreCase("all")) {
                        var n = ctx.intArg(1, 1, 1000);
                        if (n.isEmpty()) {
                            return;
                        }
                        amount = n.getAsInt();
                    }
                    Player p = ctx.player();
                    plugin.crates().openMany(p, crate, amount).thenAccept(r -> {
                        if (r.opened() == 0) {
                            plugin.crates().report(p, crate, r.result(), null);
                            return;
                        }
                        Placeholders ph = plugin.crates().placeholders(crate).add("count", r.opened());
                        plugin.messages().send(p, "mass.header", ph);
                        r.won().forEach((name, n) -> plugin.messages().send(p, "mass.entry",
                                Placeholders.create().parsed("reward", name).add("amount", n)));
                    });
                }).completes((sender, args) -> args.length == 1 ? crateNames(plugin).apply(sender, args)
                        : args.length == 2 ? List.of("5", "10", "all") : List.of()));
        cmd.addSub(SubCommand.of("preview").aliases("view").playerOnly().minArgs(1).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
            if (crate != null) {
                new PreviewMenu(plugin, crate, ctx.player()).open(ctx.player());
            }
        }).completes(crateNames(plugin)));
        cmd.addSub(SubCommand.of("keys").executes(ctx -> {
            if (ctx.size() >= 1 && !plugin.nexus().permissions().has(ctx.sender(), "nexuscrates.admin.keys")) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            if (ctx.size() == 0 && !ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            String name = ctx.size() >= 1 ? ctx.arg(0) : ctx.player().getName();
            withPlayer(plugin, ctx.sender(), name, (uuid, display) -> plugin.crates().lookupKeys(uuid).thenAccept(map ->
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        plugin.messages().send(ctx.sender(), "keys.header", Placeholders.of("player", display));
                        Player online = plugin.getServer().getPlayer(uuid);
                        for (Crate crate : plugin.catalog().all()) {
                            int physical = online == null ? 0 : plugin.crates().physicalKeys(online, crate);
                            plugin.messages().send(ctx.sender(), "keys.entry", plugin.crates().placeholders(crate)
                                    .add("virtual_keys", map.getOrDefault(crate.id(), 0)).add("physical_keys", physical));
                        }
                    })));
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, "nexuscrates.admin.keys")
                ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("givekey").aliases("give").permission("nexuscrates.admin.keys").minArgs(2).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(1));
            if (crate == null) {
                return;
            }
            var amountArg = ctx.size() >= 3 ? ctx.intArg(2, 1, 10_000) : java.util.OptionalInt.of(1);
            if (amountArg.isEmpty()) {
                return;
            }
            int amount = amountArg.getAsInt();
            String type = ctx.size() >= 4 ? ctx.arg(3).toLowerCase(Locale.ROOT)
                    : !crate.keyMode().physical() ? "virtual" : !crate.keyMode().virtual() ? "physical"
                    : plugin.settingsFile().getString("keys.default-give-type", "physical").toLowerCase(Locale.ROOT);
            if (!type.equals("virtual") && !type.equals("physical")) {
                plugin.messages().send(ctx.sender(), "admin.bad-key-type", Placeholders.of("type", type));
                return;
            }
            if (ctx.arg(0).equals("*") || ctx.arg(0).equalsIgnoreCase("all")) {
                int count = 0;
                for (Player p : plugin.getServer().getOnlinePlayers()) {
                    giveKeys(plugin, p.getUniqueId(), p, crate, amount, type);
                    count++;
                }
                plugin.messages().send(ctx.sender(), "admin.keys-given-all", plugin.crates().placeholders(crate)
                        .add("amount", amount).add("count", count).add("type", type));
                return;
            }
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (type.equals("physical")) {
                if (target == null) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                    return;
                }
                giveKeys(plugin, target.getUniqueId(), target, crate, amount, type);
                plugin.messages().send(ctx.sender(), "admin.keys-given", plugin.crates().placeholders(crate)
                        .add("amount", amount).add("player", target.getName()).add("type", type));
                return;
            }
            withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, display) -> {
                giveKeys(plugin, uuid, plugin.getServer().getPlayer(uuid), crate, amount, type);
                plugin.messages().send(ctx.sender(), "admin.keys-given", plugin.crates().placeholders(crate)
                        .add("amount", amount).add("player", display).add("type", type));
            });
        }).completes((sender, args) -> switch (args.length) {
            case 1 -> {
                List<String> names = new ArrayList<>(online(plugin));
                names.add("*");
                yield names;
            }
            case 2 -> crateIds(plugin);
            case 3 -> List.of("1", "5", "10");
            case 4 -> List.of("physical", "virtual");
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("takekey").aliases("take").permission("nexuscrates.admin.keys").minArgs(2).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(1));
            if (crate == null) {
                return;
            }
            var amountArg = ctx.size() >= 3 ? ctx.intArg(2, 1, 10_000) : java.util.OptionalInt.of(1);
            if (amountArg.isEmpty()) {
                return;
            }
            int amount = amountArg.getAsInt();
            withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, display) ->
                    plugin.crates().giveVirtual(uuid, crate.id(), -amount).thenAccept(n -> plugin.messages().send(ctx.sender(),
                            n < 0 ? "admin.not-enough-keys" : "admin.keys-taken", plugin.crates().placeholders(crate)
                                    .add("amount", amount).add("player", display))));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : args.length == 2 ? crateIds(plugin) : List.of()));
        cmd.addSub(SubCommand.of("create").permission("nexuscrates.admin.edit").minArgs(1).executes(ctx -> {
            if (!plugin.catalog().create(ctx.arg(0))) {
                plugin.messages().send(ctx.sender(), "admin.create-failed", Placeholders.of("crate", ctx.arg(0)));
                return;
            }
            plugin.messages().send(ctx.sender(), "admin.created", Placeholders.of("crate", ctx.arg(0).toLowerCase(Locale.ROOT)));
        }));
        cmd.addSub(SubCommand.of("setblock").aliases("set").permission("nexuscrates.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
            if (crate == null) {
                return;
            }
            Block block = ctx.player().getTargetBlockExact(6);
            if (block == null || block.getType().isAir()) {
                plugin.messages().send(ctx.sender(), "admin.look-at-block");
                return;
            }
            if (!plugin.catalog().addBlock(crate.id(), block.getLocation())) {
                plugin.messages().send(ctx.sender(), "admin.already-crate");
                return;
            }
            plugin.holograms().respawnAll();
            plugin.messages().send(ctx.sender(), "admin.block-set", plugin.crates().placeholders(crate)
                    .add("x", block.getX()).add("y", block.getY()).add("z", block.getZ()));
        }).completes(crateNames(plugin)));
        cmd.addSub(SubCommand.of("removeblock").aliases("unset").permission("nexuscrates.admin.edit").playerOnly().executes(ctx -> {
            Block block = ctx.player().getTargetBlockExact(6);
            Crate removed = block == null ? null : plugin.catalog().removeBlock(block.getLocation());
            if (removed == null) {
                plugin.messages().send(ctx.sender(), "admin.not-a-crate");
                return;
            }
            plugin.holograms().respawnAll();
            plugin.messages().send(ctx.sender(), "admin.block-removed", plugin.crates().placeholders(removed));
        }));
        cmd.addSub(SubCommand.of("addreward").permission("nexuscrates.admin.edit").playerOnly().minArgs(2).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
            if (crate == null) {
                return;
            }
            ItemStack hand = ctx.player().getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.messages().send(ctx.sender(), "admin.hold-item");
                return;
            }
            double weight = 10;
            if (ctx.size() >= 3) {
                var w = ctx.doubleArg(2, 0.0001, 1_000_000);
                if (w.isEmpty()) {
                    return;
                }
                weight = w.getAsDouble();
            }
            if (!plugin.catalog().addItemReward(crate.id(), ctx.arg(1), hand, weight)) {
                plugin.messages().send(ctx.sender(), "admin.bad-reward-id", Placeholders.of("reward", ctx.arg(1)));
                return;
            }
            Crate updated = plugin.catalog().get(crate.id());
            CrateReward added = updated.reward(ctx.arg(1));
            plugin.messages().send(ctx.sender(), "admin.reward-added", plugin.crates().placeholders(updated)
                    .add("reward_id", added.id()).add("chance", plugin.crates().formatChance(updated.chance(added))));
        }).completes((sender, args) -> args.length == 1 ? crateIds(plugin) : args.length == 3 ? List.of("1", "10", "50") : List.of()));
        cmd.addSub(SubCommand.of("removereward").permission("nexuscrates.admin.edit").minArgs(2).executes(ctx -> {
            if (!plugin.catalog().removeReward(ctx.arg(0), ctx.arg(1))) {
                plugin.messages().send(ctx.sender(), "admin.unknown-reward", Placeholders.of("reward", ctx.arg(1), "crate_id", ctx.arg(0)));
                return;
            }
            plugin.messages().send(ctx.sender(), "admin.reward-removed", Placeholders.of("reward", ctx.arg(1), "crate_id", ctx.arg(0)));
        }).completes(rewardIds(plugin)));
        cmd.addSub(SubCommand.of("setweight").permission("nexuscrates.admin.edit").minArgs(3).executes(ctx -> {
            var w = ctx.doubleArg(2, 0, 1_000_000);
            if (w.isEmpty()) {
                return;
            }
            if (!plugin.catalog().setWeight(ctx.arg(0), ctx.arg(1), w.getAsDouble())) {
                plugin.messages().send(ctx.sender(), "admin.unknown-reward", Placeholders.of("reward", ctx.arg(1), "crate_id", ctx.arg(0)));
                return;
            }
            Crate c = plugin.catalog().get(ctx.arg(0));
            plugin.messages().send(ctx.sender(), "admin.weight-set", plugin.crates().placeholders(c).add("reward_id", ctx.arg(1))
                    .add("chance", plugin.crates().formatChance(c.chance(c.reward(ctx.arg(1))))));
        }).completes(rewardIds(plugin)));
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            plugin.messages().send(ctx.sender(), "list.header", Placeholders.of("count", plugin.catalog().all().size()));
            for (Crate crate : plugin.catalog().all()) {
                plugin.messages().send(ctx.sender(), "list.entry", plugin.crates().placeholders(crate)
                        .add("rewards", crate.rewards().size()).add("blocks", crate.blocks().size())
                        .add("mode", crate.keyMode().name().toLowerCase(Locale.ROOT))
                        .add("animation", crate.animation().name().toLowerCase(Locale.ROOT)));
            }
        }));
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission("nexuscrates.admin.edit").playerOnly().executes(ctx -> {
            if (ctx.size() == 0) {
                new CrateListEditorMenu(plugin).open(ctx.player());
                return;
            }
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
            if (crate != null) {
                new CrateEditorMenu(plugin, crate.id()).parent(new CrateListEditorMenu(plugin)).open(ctx.player());
            }
        }).completes(crateNames(plugin)));
        cmd.addSub(SubCommand.of("delete").permission("nexuscrates.admin.edit").minArgs(1).executes(ctx -> {
            Crate crate = crate(plugin, ctx.sender(), ctx.arg(0));
            if (crate == null) {
                return;
            }
            if (ctx.size() < 2 || !ctx.arg(1).equalsIgnoreCase("confirm")) {
                plugin.messages().send(ctx.sender(), "editor.delete-confirm-command", plugin.crates().placeholders(crate));
                return;
            }
            plugin.catalog().deleteCrate(crate.id());
            plugin.holograms().respawnAll();
            plugin.nexus().audit().record(ctx.sender(), plugin, "crate.delete", crate.id(), "");
            plugin.messages().send(ctx.sender(), "editor.crate-deleted", Placeholders.of("crate_id", crate.id()));
        }).completes(crateNames(plugin)));
        cmd.addSub(SubCommand.of("stats").aliases("statistics").permission(StatsMenu.PERMISSION).executes(ctx -> {
            Crate crate = ctx.size() >= 1 ? crate(plugin, ctx.sender(), ctx.arg(0)) : null;
            if (ctx.size() >= 1 && crate == null) {
                return;
            }
            if (ctx.isPlayer()) {
                new StatsMenu(plugin, ctx.player(), crate == null ? null : crate.id()).open(ctx.player());
                return;
            }
            statsInChat(plugin, ctx.sender(), crate);
        }).completes(crateNames(plugin)));
        cmd.addSub(SubCommand.of("reload").permission("nexuscrates.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.catalog().all().size()));
        }));
        return cmd;
    }

    /** /crate stats from the console: totals per crate, or one crate's prizes. */
    private static void statsInChat(NexusCrates plugin, CommandSender sender, Crate crate) {
        if (crate == null) {
            plugin.crates().log().totals().thenAccept(totals -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                plugin.messages().send(sender, "stats.header-all");
                for (Crate c : plugin.catalog().all()) {
                    plugin.messages().send(sender, "stats.crate-line", plugin.crates().placeholders(c)
                            .add("opens", totals.getOrDefault(c.id(), 0)));
                }
            }));
            return;
        }
        plugin.crates().log().stats(crate.id()).thenAccept(st -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(sender, "stats.header", plugin.crates().placeholders(crate)
                    .add("opens", st.opens()).add("players", st.players()));
            for (CrateReward r : crate.rewards()) {
                int wins = st.wins().getOrDefault(r.id(), 0);
                plugin.messages().send(sender, "stats.prize-line", plugin.crates().placeholders(crate)
                        .parsed("reward", r.name()).add("wins", wins)
                        .add("actual", plugin.crates().formatChance(st.opens() == 0 ? 0 : wins * 100.0 / st.opens()))
                        .add("chance", plugin.crates().formatChance(crate.chance(r))));
            }
        }));
    }

    private static void giveKeys(NexusCrates plugin, UUID uuid, Player online, Crate crate, int amount, String type) {
        if (type.equals("physical") && online != null) {
            plugin.crates().givePhysical(online, crate, amount);
        } else {
            plugin.crates().giveVirtual(uuid, crate.id(), amount);
        }
        if (online != null) {
            plugin.messages().send(online, "keys.received", plugin.crates().placeholders(crate).add("amount", amount));
        }
    }

    private static Crate crate(NexusCrates plugin, CommandSender sender, String id) {
        Crate crate = plugin.catalog().get(id);
        if (crate == null) {
            plugin.messages().send(sender, "error.unknown-crate", Placeholders.of("crate", id));
        }
        return crate;
    }

    /** Resolves an online or previously seen player, then runs {@code action} on the main thread. */
    private static void withPlayer(NexusCrates plugin, CommandSender sender, String name, java.util.function.BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        plugin.nexus().players().lookup(name).thenAccept(rec -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (rec.isEmpty()) {
                plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            } else {
                action.accept(rec.get().uuid(), rec.get().name());
            }
        }));
    }

    private static List<String> crateIds(NexusCrates plugin) {
        return plugin.catalog().all().stream().map(Crate::id).toList();
    }

    private static BiFunction<CommandSender, String[], List<String>> crateNames(NexusCrates plugin) {
        return (sender, args) -> args.length == 1 ? crateIds(plugin) : List.of();
    }

    private static BiFunction<CommandSender, String[], List<String>> rewardIds(NexusCrates plugin) {
        return (sender, args) -> {
            if (args.length == 1) {
                return crateIds(plugin);
            }
            Crate c = plugin.catalog().get(args[0]);
            return args.length == 2 && c != null ? c.rewards().stream().map(CrateReward::id).toList() : List.of();
        };
    }

    private static List<String> online(NexusCrates plugin) {
        return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
