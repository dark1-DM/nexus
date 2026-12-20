package dev.nexus.alliances.command;

import dev.nexus.alliances.AllianceService;
import dev.nexus.alliances.NexusAlliances;
import dev.nexus.alliances.Org;
import dev.nexus.alliances.Relation;
import dev.nexus.alliances.Result;
import dev.nexus.alliances.menu.AlliancesMenu;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** /alliance: menu, list, ally, accept, deny, break, war, truce. */
public final class AllianceCommands {

    private AllianceCommands() {
    }

    /** The organisation the player acts for: one they may manage, else any they belong to. */
    public static Org myOrg(AllianceService service, Player player) {
        Comparator<Org> byKind = Comparator.comparing(Org::kind);
        return service.managedBy(player.getUniqueId()).stream().min(byKind)
                .orElseGet(() -> service.orgsOf(player.getUniqueId()).stream().min(byKind).orElse(null));
    }

    public static Org find(AllianceService service, String name) {
        for (Org o : service.allOrgs()) {
            if (o.name().equalsIgnoreCase(name)) {
                return o;
            }
        }
        return null;
    }

    public static void registerAll(NexusAlliances plugin) {
        MessageBundle msg = plugin.messages();
        AllianceService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "alliance", "alliance", List.of("ally", "diplomacy"), "nexusalliances.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
                return;
            }
            Org me = myOrg(service, ctx.player());
            if (me == null) {
                ctx.reply("error.no-org");
                return;
            }
            new AlliancesMenu(plugin, me).open(ctx.player());
        });
        cmd.addSub(SubCommand.of("list").playerOnly().executes(ctx -> {
            Org me = myOrg(service, ctx.player());
            if (me == null) {
                ctx.reply("error.no-org");
                return;
            }
            ctx.reply("info.list-header");
            for (Relation r : new Relation[]{Relation.ALLIED, Relation.WAR, Relation.TRUCE}) {
                for (Org o : service.related(me, r)) {
                    ctx.reply("info.list-line", Placeholders.of("other", o.name(), "state", r.name().toLowerCase(Locale.ROOT)));
                }
            }
        }));
        action(cmd, plugin, "ally", service::propose);
        action(cmd, plugin, "accept", service::accept);
        action(cmd, plugin, "deny", service::deny);
        action(cmd, plugin, "withdraw", service::withdraw);
        action(cmd, plugin, "break", service::breakAlliance);
        action(cmd, plugin, "war", service::declareWar);
        action(cmd, plugin, "truce", service::offerTruce);
        action(cmd, plugin, "accept-truce", service::acceptTruce);
        plugin.nexus().commands().register(cmd);
    }

    @FunctionalInterface
    public interface Act {
        Result run(java.util.UUID actor, Org org, Org other);
    }

    private static void action(NexusCommand cmd, NexusAlliances plugin, String name, Act act) {
        AllianceService service = plugin.service();
        cmd.addSub(SubCommand.of(name).playerOnly().minArgs(1).executes(ctx -> {
            Org me = myOrg(service, ctx.player());
            if (me == null) {
                ctx.reply("error.no-org");
                return;
            }
            Org other = find(service, ctx.joined(0));
            Result r = act.run(ctx.player().getUniqueId(), me, other);
            ctx.reply(r.key());
        }).completes((s, args) -> args.length == 1 ? service.allOrgs().stream().map(Org::name).toList() : List.of()));
    }
}
