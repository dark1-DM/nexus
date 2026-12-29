package dev.nexus.cooking.command;

import dev.nexus.cooking.CookingService;
import dev.nexus.cooking.Defs;
import dev.nexus.cooking.NexusCooking;
import dev.nexus.cooking.Station;
import dev.nexus.cooking.menu.RecipeBookMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** /cooking: recipes, guide, buffs, stats, give, discover, reload. */
public final class CookingCommands {

    private CookingCommands() {
    }

    public static void registerAll(NexusCooking plugin) {
        MessageBundle msg = plugin.messages();
        CookingService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "cooking", "cooking", List.of("cook"), "nexuscooking.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                openBook(plugin, ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("recipes").playerOnly().executes(ctx -> openBook(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("guide").executes(ctx -> msg.send(ctx.sender(), "guide")));
        cmd.addSub(SubCommand.of("buffs").playerOnly().executes(ctx -> {
            var list = s.activeBuffs(ctx.player().getUniqueId());
            if (list.isEmpty()) {
                ctx.reply("buffs.none");
            }
            for (CookingService.ActiveBuff b : list) {
                var d = s.dishes().get(b.dish());
                ctx.reply("buffs.line", Placeholders.of("name", d == null ? b.dish() : d.name(), "seconds", Math.max(0, (b.until() - System.currentTimeMillis()) / 1000)));
            }
        }));
        cmd.addSub(SubCommand.of("stats").playerOnly().executes(ctx -> {
            try {
                long[] t = s.store().totals(ctx.player().getUniqueId());
                ctx.reply("stats", Placeholders.of("cooked", t[0], "eaten", t[1]));
            } catch (SQLException e) {
                ctx.reply("error");
            }
        }));
        cmd.addSub(SubCommand.of("give").permission("nexuscooking.admin.give").minArgs(3).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            String kind = ctx.arg(1).toLowerCase(Locale.ROOT);
            String id = ctx.arg(2).toLowerCase(Locale.ROOT);
            int amount = ctx.intArg(3, 1, 64).orElse(1);
            ItemStack item = null;
            switch (kind) {
                case "station" -> {
                    try {
                        item = s.stationItem(Station.Kind.valueOf(id.toUpperCase(Locale.ROOT)), amount);
                    } catch (IllegalArgumentException ignored) {
                        item = null;
                    }
                }
                case "dish" -> item = s.dishes().get(id) == null ? null : s.dishItem(s.dishes().get(id), 0, amount);
                case "cookbook" -> item = s.books().get(id) == null ? null : s.cookbook(s.books().get(id), amount);
                default -> {
                }
            }
            if (item == null) {
                ctx.reply("give.unknown");
                return;
            }
            target.getInventory().addItem(item).values().forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
            ctx.reply("give.ok", Placeholders.of("player", target.getName()));
        }).completes((sender, a) -> {
            if (a.length == 2) {
                return List.of("station", "dish", "cookbook");
            }
            if (a.length == 3) {
                return switch (a[1].toLowerCase(Locale.ROOT)) {
                    case "station" -> List.of("pot", "grill", "board");
                    case "dish" -> new ArrayList<>(s.dishes().keySet());
                    case "cookbook" -> new ArrayList<>(s.books().keySet());
                    default -> List.of();
                };
            }
            return List.of();
        }));
        cmd.addSub(SubCommand.of("discover").permission("nexuscooking.admin.players").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            int n = 0;
            try {
                for (Defs.Recipe r : s.recipes().values()) {
                    if ((ctx.arg(1).equalsIgnoreCase("all") || r.id().equals(ctx.arg(1).toLowerCase(Locale.ROOT))) && s.store().discover(target.getUniqueId(), r.id())) {
                        n++;
                    }
                }
            } catch (SQLException e) {
                ctx.reply("error");
                return;
            }
            ctx.reply("discover", Placeholders.of("count", n));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexuscooking.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    public static void openBook(NexusCooking plugin, Player p) {
        UUID id = p.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Set<String> known;
            try {
                known = plugin.service().store().discovered(id);
            } catch (SQLException e) {
                known = Set.of();
            }
            Set<String> fin = known;
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player online = Bukkit.getPlayer(id);
                if (online != null) {
                    new RecipeBookMenu(plugin, fin).open(online);
                }
            });
        });
    }
}
