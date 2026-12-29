package dev.nexus.exploration.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.exploration.Catalog;
import dev.nexus.exploration.ExplorationService;
import dev.nexus.exploration.NexusExploration;
import dev.nexus.exploration.TreasureMaps;
import dev.nexus.exploration.menu.AtlasMenu;
import dev.nexus.exploration.menu.CodexMenu;
import dev.nexus.exploration.menu.RelicsMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** /explore: codex, atlas, relics, stats, track, map, relic, grant, forget, reload. */
public final class ExploreCommands {

    private ExploreCommands() {
    }

    public static void registerAll(NexusExploration plugin) {
        MessageBundle msg = plugin.messages();
        ExplorationService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "explore", "explore", List.of("codex", "atlas"),
                "nexusexploration.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new CodexMenu(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("codex").playerOnly().executes(ctx -> new CodexMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("atlas").playerOnly().executes(ctx -> new AtlasMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("relics").playerOnly().executes(ctx -> new RelicsMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("stats").executes(ctx -> {
            Player target = ctx.size() > 0 && ctx.sender().hasPermission("nexusexploration.admin.players") ? ctx.onlinePlayerArg(0).orElse(null) : ctx.isPlayer() ? ctx.player() : null;
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0, "")));
                return;
            }
            var id = target.getUniqueId();
            String breakdown = service.statsByCategory(id).entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", "));
            msg.send(ctx.sender(), "stats", Placeholders.create().add("player", target.getName()).add("found", service.discovered(id).size())
                    .add("codex", service.codexFound(id)).add("total", service.codexTotal())
                    .add("pages", service.catalog().pages().stream().filter(p -> service.pageDone(id, p.id())).count()).add("breakdown", breakdown.isEmpty() ? "-" : breakdown));
        }));
        cmd.addSub(SubCommand.of("track").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            if (ctx.arg(0).equalsIgnoreCase("clear")) {
                plugin.maps().stop(p.getUniqueId());
                p.setCompassTarget(p.getWorld().getSpawnLocation());
                ctx.reply("track.cleared");
                return;
            }
            String key = ctx.arg(0).toLowerCase(Locale.ROOT);
            var found = service.foundAt(p.getUniqueId(), key);
            if (found.isEmpty()) {
                ctx.reply("error.unknown-poi", Placeholders.of("key", key));
                return;
            }
            var f = found.get();
            var w = Bukkit.getWorld(f.world());
            if (w == null) {
                ctx.reply("error.no-world");
                return;
            }
            if (p.getWorld().equals(w)) {
                p.setCompassTarget(new Location(w, f.x(), f.y(), f.z()));
            }
            ctx.reply("track.set", Placeholders.create().parsed("name", service.displayName(key)));
        }).completes((s, a) -> {
            if (a.length != 1 || !(s instanceof Player p)) {
                return List.of();
            }
            List<String> out = new ArrayList<>(List.of("clear"));
            service.discovered(p.getUniqueId()).stream().filter(k -> k.startsWith("structure:") || k.startsWith("poi:") || k.startsWith("landmark:")).forEach(out::add);
            return out;
        }));
        cmd.addSub(SubCommand.of("map").permission("nexusexploration.admin.world").minArgs(2).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("give")) {
                msg.send(ctx.sender(), "help");
                return;
            }
            Player target = ctx.onlinePlayerArg(1).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(1)));
                return;
            }
            if (service.structures() == null) {
                ctx.reply("error.no-structures");
                return;
            }
            ItemStack item = null;
            String name = "";
            if (ctx.size() > 2) {
                String tmpl = ctx.arg(2).toLowerCase(Locale.ROOT);
                for (var p : service.structures().placements()) {
                    if (p.standing() && p.template().equals(tmpl)) {
                        name = service.displayName("structure:" + tmpl);
                        item = plugin.maps().mapFor(new TreasureMaps.Target(p.world(), p.x() + p.width() / 2, p.y(), p.z() + p.depth() / 2, "structure:" + tmpl, name));
                        break;
                    }
                }
            } else {
                item = plugin.maps().randomMap();
                if (item != null) {
                    name = plugin.maps().targetOf(item).name();
                }
            }
            if (item == null) {
                ctx.reply("treasure.none");
                return;
            }
            for (ItemStack rest : target.getInventory().addItem(item).values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), rest);
            }
            ctx.reply("treasure.given", Placeholders.create().add("player", target.getName()).parsed("name", name));
        }));
        cmd.addSub(SubCommand.of("relic").permission("nexusexploration.admin.world").minArgs(1).executes(ctx -> relic(plugin, ctx))
                .completes((s, a) -> a.length == 1 ? List.of("list", "bind", "unbind", "release") : a.length == 2 ? service.catalog().relics().stream().map(Catalog.RelicDef::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("grant").permission("nexusexploration.admin.players").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            try {
                boolean ok = service.discover(target, ctx.arg(1), null);
                ctx.reply(ok ? "admin.discovered" : "admin.already", Placeholders.of("player", target.getName(), "key", ctx.arg(1).toLowerCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                ctx.reply("error.bad-key");
            }
        }));
        cmd.addSub(SubCommand.of("forget").permission("nexusexploration.admin.players").minArgs(1).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            String key = ctx.size() > 1 ? ctx.arg(1).toLowerCase(Locale.ROOT) : null;
            var data = service.rawData(target.getUniqueId());
            if (data != null) {
                service.unload(target.getUniqueId());
            }
            service.store().removeDiscovery(target.getUniqueId(), key).thenAccept(n -> Bukkit.getScheduler().runTask(plugin, () -> {
                service.load(target);
                ctx.reply("admin.forgot", Placeholders.of("n", n, "player", target.getName()));
            }));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusexploration.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("admin.reloaded", Placeholders.of("pages", service.catalog().pages().size(), "relics", service.catalog().relics().size()));
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void relic(NexusExploration plugin, dev.nexus.core.command.CommandContext ctx) {
        ExplorationService service = plugin.service();
        String action = ctx.arg(0).toLowerCase(Locale.ROOT);
        if (action.equals("list")) {
            for (ExplorationService.RelicState s : service.relics()) {
                String state = s.claimed() ? "found by " + s.row().claimedName() : s.bound() ? "waiting at " + s.row().x() + " " + s.row().y() + " " + s.row().z() : "not placed";
                ctx.reply("relic.list-line", Placeholders.of("id", s.def().id(), "state", state));
            }
            return;
        }
        if (ctx.size() < 2) {
            plugin.messages().send(ctx.sender(), "help");
            return;
        }
        String id = ctx.arg(1).toLowerCase(Locale.ROOT);
        Catalog.RelicDef def = service.catalog().relic(id);
        if (def == null) {
            ctx.reply("error.no-relic", Placeholders.of("id", id));
            return;
        }
        switch (action) {
            case "bind" -> {
                if (!ctx.isPlayer()) {
                    return;
                }
                Block b = ctx.player().getTargetBlockExact(6);
                if (b == null) {
                    ctx.reply("error.no-block");
                    return;
                }
                service.unbind(id).thenCompose(x -> service.bind(id, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), 0)).thenAccept(ok ->
                        ctx.reply("relic.bound", Placeholders.create().add("id", id).add("x", b.getX()).add("y", b.getY()).add("z", b.getZ())));
            }
            case "unbind" -> service.unbind(id).thenAccept(ok -> ctx.reply("relic.unbound", Placeholders.of("id", id)));
            case "release" -> service.release(id).thenAccept(ok -> ctx.reply("relic.released", Placeholders.of("id", id)));
            default -> plugin.messages().send(ctx.sender(), "help");
        }
    }
}
