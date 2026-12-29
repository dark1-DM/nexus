package dev.nexus.alchemy.command;

import dev.nexus.alchemy.AlchemyService;
import dev.nexus.alchemy.Defs;
import dev.nexus.alchemy.NexusAlchemy;
import dev.nexus.alchemy.Station;
import dev.nexus.alchemy.menu.RecipeBookMenu;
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

/** /alchemy: recipes, guide, sickness, stats, give, discover, reload. */
public final class AlchemyCommands {

    private AlchemyCommands() {
    }

    public static void registerAll(NexusAlchemy plugin) {
        MessageBundle msg = plugin.messages();
        AlchemyService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "alchemy", "alchemy", List.of("brew"), "nexusalchemy.use", msg);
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
        cmd.addSub(SubCommand.of("sickness").playerOnly().executes(ctx -> ctx.reply("sickness", Placeholders.of("stacks", s.sicknessOf(ctx.player().getUniqueId()), "limit", s.settings().maxSickness()))));
        cmd.addSub(SubCommand.of("stats").playerOnly().executes(ctx -> {
            try {
                long[] t = s.store().totals(ctx.player().getUniqueId());
                ctx.reply("stats", Placeholders.of("brewed", t[0], "drunk", t[1]));
            } catch (SQLException e) {
                ctx.reply("error");
            }
        }));
        cmd.addSub(SubCommand.of("give").permission("nexusalchemy.admin.give").minArgs(3).executes(ctx -> {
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
                    if (id.equals("cauldron") || id.equals("barrel")) {
                        item = s.stationItem(Station.Kind.valueOf(id.toUpperCase(Locale.ROOT)), amount);
                    }
                }
                case "ingredient" -> item = s.ingredients().get(id) == null ? null : s.ingredient(s.ingredients().get(id), amount, 0);
                case "flask" -> {
                    Defs.PotionDef pd = s.potions().get(id);
                    item = pd == null ? null : s.flask(pd, 0, pd.doses());
                }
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
                return List.of("station", "ingredient", "flask");
            }
            if (a.length == 3) {
                return switch (a[1].toLowerCase(Locale.ROOT)) {
                    case "station" -> List.of("cauldron", "barrel");
                    case "ingredient" -> new ArrayList<>(s.ingredients().keySet());
                    case "flask" -> new ArrayList<>(s.potions().keySet());
                    default -> List.of();
                };
            }
            return List.of();
        }));
        cmd.addSub(SubCommand.of("discover").permission("nexusalchemy.admin.players").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            int n = 0;
            try {
                for (Defs.RecipeDef r : s.recipes().values()) {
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
        cmd.addSub(SubCommand.of("reload").permission("nexusalchemy.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    public static void openBook(NexusAlchemy plugin, Player p) {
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
