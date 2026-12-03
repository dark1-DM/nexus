package dev.nexus.combat.command;

import dev.nexus.combat.CombatService;
import dev.nexus.combat.NexusCombat;
import dev.nexus.combat.menu.CombatMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/** Registers /combat (status, admin tag/untag/reload) and /pvp (toggle). Names and aliases come from config.yml. */
public final class CombatCommands {

    private CombatCommands() {
    }

    public static void registerAll(NexusCombat plugin) {
        plugin.nexus().commands().register(combat(plugin));
        if (plugin.combat().settings().allowPvpToggle()) {
            plugin.nexus().commands().register(pvp(plugin));
        }
    }

    static NexusCommand combat(NexusCombat plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "combat", "combat",
                List.of("ct", "combattag"), "nexuscombat.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new CombatMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly()
                .executes(ctx -> new CombatMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("status").executes(ctx -> {
            Player target = ctx.isPlayer() ? ctx.player() : null;
            if (ctx.size() >= 1) {
                if (!plugin.nexus().permissions().has(ctx.sender(), "nexuscombat.admin.status")) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                target = plugin.getServer().getPlayerExact(ctx.arg(0));
                if (target == null) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                    return;
                }
            }
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            status(plugin, ctx.sender(), target);
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, "nexuscombat.admin.status")
                ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("tag").permission("nexuscombat.admin.tag").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            plugin.combat().tag(target, ctx.isPlayer() && !ctx.player().equals(target) ? ctx.player() : null);
            plugin.messages().send(ctx.sender(), "admin.tagged", Placeholders.of("player", target.getName()));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("untag").permission("nexuscombat.admin.tag").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            plugin.combat().untag(target, true, dev.nexus.combat.event.CombatUntagEvent.Reason.ADMIN);
            plugin.messages().send(ctx.sender(), "admin.untagged", Placeholders.of("player", target.getName()));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("zones").aliases("safezones").permission("nexuscombat.admin.zones").executes(ctx -> {
            if (!plugin.combat().settings().safeZones()) {
                plugin.messages().send(ctx.sender(), "safezone.list-disabled");
                return;
            }
            var areas = plugin.zones().areas();
            var sources = plugin.zones().sources();
            if (areas.isEmpty() && sources.isEmpty()) {
                plugin.messages().send(ctx.sender(), "safezone.list-empty");
            } else {
                plugin.messages().send(ctx.sender(), "safezone.list-header");
                areas.forEach((name, area) -> plugin.messages().send(ctx.sender(), "safezone.list-line",
                        Placeholders.of("zone", name, "where", area.toString())));
                sources.forEach(src -> plugin.messages().send(ctx.sender(), "safezone.list-source", Placeholders.of("source", src.name())));
            }
            if (ctx.isPlayer()) {
                String zone = plugin.zones().zoneAt(ctx.player().getLocation());
                plugin.messages().send(ctx.sender(), zone == null ? "safezone.not-here" : "safezone.here", Placeholders.of("zone", zone == null ? "" : zone));
            }
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexuscombat.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded");
        }));
        return cmd;
    }

    static NexusCommand pvp(NexusCombat plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "pvp", "pvp",
                List.of("togglepvp"), "nexuscombat.pvp", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            toggle(plugin, ctx.player(), !plugin.combat().pvpEnabled(ctx.player()));
        });
        cmd.addSub(SubCommand.of("on").aliases("enable").playerOnly().executes(ctx -> toggle(plugin, ctx.player(), true)));
        cmd.addSub(SubCommand.of("off").aliases("disable").playerOnly().executes(ctx -> toggle(plugin, ctx.player(), false)));
        cmd.addSub(SubCommand.of("status").playerOnly().executes(ctx -> status(plugin, ctx.sender(), ctx.player())));
        return cmd;
    }

    /** Turns PvP on or off; turning it on also ends new-player protection. */
    public static void toggle(NexusCombat plugin, Player player, boolean on) {
        CombatService combat = plugin.combat();
        if (on && combat.protectionMinutesLeft(player) > 0) {
            combat.endProtection(player);
            plugin.messages().send(player, "protection.ended");
            if (combat.pvpEnabled(player)) {
                return;
            }
        }
        if (on == combat.pvpEnabled(player)) {
            plugin.messages().send(player, on ? "pvp.already-on" : "pvp.already-off");
            return;
        }
        String key = combat.setPvp(player, on);
        plugin.messages().send(player, key, Placeholders.of("seconds", combat.settings().tagSeconds(),
                "time", plugin.nexus().time().formatMillis(combat.toggleCooldownLeft(player))));
        if (key.startsWith("pvp.toggled")) {
            plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.toggle", "click"));
        }
    }

    static void status(NexusCombat plugin, CommandSender to, Player target) {
        CombatService combat = plugin.combat();
        UUID id = target.getUniqueId();
        Placeholders ph = Placeholders.create().add("player", target.getName())
                .add("seconds", (combat.remainingMillis(id) + 999) / 1000)
                .add("opponent", combat.opponent(id).map(o -> plugin.getServer().getOfflinePlayer(o).getName()).orElse("-"))
                .add("pvp", plugin.messages().file().getString(combat.pvpEnabled(target) ? "format.on" : "format.off", "on"))
                .add("protection", plugin.nexus().time().formatSeconds(combat.protectionMinutesLeft(target) * 60));
        plugin.messages().send(to, combat.isTagged(id) ? "status.tagged" : "status.safe", ph);
    }

    private static List<String> online(NexusCombat plugin) {
        return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
