package dev.nexus.farming.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.farming.CropDef;
import dev.nexus.farming.Device;
import dev.nexus.farming.FarmService;
import dev.nexus.farming.FarmStore;
import dev.nexus.farming.Fertiliser;
import dev.nexus.farming.NexusFarming;
import dev.nexus.farming.menu.CropGuideMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /farming: guide, crops, season, stats, look, give, sweep, reload. */
public final class FarmCommands {

    private FarmCommands() {
    }

    public static void registerAll(NexusFarming plugin) {
        MessageBundle msg = plugin.messages();
        FarmService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "farming", "farming", List.of("farm", "crops"), "nexusfarming.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new CropGuideMenu(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("guide").playerOnly().executes(ctx -> new CropGuideMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("crops").executes(ctx -> {
            for (CropDef d : s.crops().values()) {
                ctx.reply("crops.line", Placeholders.create().add("name", d.name()).add("minutes", d.growthMinutes()).add("seasons", d.seasons().isEmpty() ? "all" : String.join(", ", d.seasons())));
            }
        }));
        cmd.addSub(SubCommand.of("season").executes(ctx -> {
            String world = ctx.isPlayer() ? ctx.player().getWorld().getName() : plugin.getServer().getWorlds().get(0).getName();
            String id = s.seasons().season(world);
            if (id == null) {
                ctx.reply("season.none");
                return;
            }
            StringBuilder good = new StringBuilder();
            for (CropDef d : s.crops().values()) {
                if (d.inSeason(id)) {
                    good.append(good.length() == 0 ? "" : ", ").append(d.name());
                }
            }
            ctx.reply("season.now", Placeholders.create().add("season", id).add("crops", good.length() == 0 ? "none" : good.toString()));
        }));
        cmd.addSub(SubCommand.of("stats").playerOnly().executes(ctx -> {
            try {
                List<FarmStore.Stat> list = s.store().stats(ctx.player().getUniqueId());
                if (list.isEmpty()) {
                    ctx.reply("stats.none");
                }
                for (FarmStore.Stat st : list) {
                    CropDef d = s.crop(st.crop());
                    ctx.reply("stats.line", Placeholders.create().add("name", d == null ? st.crop() : d.name()).add("count", st.harvested()).add("best", st.bestTier()));
                }
            } catch (SQLException e) {
                ctx.reply("error");
            }
        }));
        cmd.addSub(SubCommand.of("look").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            var block = p.getTargetBlockExact(6);
            var st = block == null ? java.util.Optional.<FarmService.Status>empty() : s.cropAt(block.getLocation());
            if (st.isEmpty()) {
                ctx.reply("look.none");
                return;
            }
            FarmService.Status x = st.get();
            ctx.reply("look.crop", Placeholders.create().add("name", x.crop().name()).add("percent", Math.round(x.fraction() * 100)).add("quality", x.quality()).add("speed", Math.round(x.speed() * 100)));
        }));
        cmd.addSub(SubCommand.of("give").permission("nexusfarming.admin.give").minArgs(3).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            String kind = ctx.arg(1).toLowerCase(Locale.ROOT);
            String id = ctx.arg(2).toLowerCase(Locale.ROOT);
            int amount = ctx.intArg(3, 1, 576).orElse(1);
            ItemStack item = null;
            switch (kind) {
                case "seed" -> item = s.crop(id) == null ? null : s.seed(s.crop(id), amount);
                case "fertiliser" -> {
                    Fertiliser f = s.fertilisers().get(id);
                    item = f == null ? null : s.fertiliser(f, amount);
                }
                case "device" -> {
                    Device d = s.devices().get(id);
                    item = d == null ? null : s.device(d, amount);
                }
                case "produce" -> item = s.crop(id) == null ? null : s.produce(s.crop(id), s.settings().tiers().get(0), amount);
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
                return List.of("seed", "fertiliser", "device", "produce");
            }
            if (a.length == 3) {
                return switch (a[1].toLowerCase(Locale.ROOT)) {
                    case "seed", "produce" -> new ArrayList<>(s.crops().keySet());
                    case "fertiliser" -> new ArrayList<>(s.fertilisers().keySet());
                    case "device" -> new ArrayList<>(s.devices().keySet());
                    default -> List.of();
                };
            }
            return List.of();
        }));
        cmd.addSub(SubCommand.of("sweep").permission("nexusfarming.admin.sweep").executes(ctx -> {
            s.sweepNow();
            ctx.reply("sweep", Placeholders.of("count", s.plotCount()));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusfarming.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }
}
