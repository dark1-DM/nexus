package dev.nexus.relationships.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.relationships.Link;
import dev.nexus.relationships.NexusRelationships;
import dev.nexus.relationships.RelService;
import dev.nexus.relationships.menu.PartnerMenu;
import dev.nexus.relationships.menu.ProposalsMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** /partner: menu, propose, accept, deny, divorce, home, sethome, tp, kiss, toggle, info, proposals, reload. */
public final class PartnerCommands {

    private PartnerCommands() {
    }

    public static void registerAll(NexusRelationships plugin) {
        MessageBundle msg = plugin.messages();
        RelService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "partner", "partner", List.of("marry", "couple"), "nexusrelationships.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new PartnerMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(target("propose", plugin, (ctx, id, name) -> service.propose(ctx.player(), id, name).thenAccept(r ->
                report(plugin, ctx.player(), r, name))));
        cmd.addSub(target("accept", plugin, (ctx, id, name) -> service.accept(ctx.player(), id, name).thenAccept(r -> report(plugin, ctx.player(), r, name))));
        cmd.addSub(target("deny", plugin, (ctx, id, name) -> service.deny(ctx.player(), id).thenAccept(ok -> main(plugin, () ->
                msg.send(ctx.player(), ok ? "info.denied" : "result.not-found", Placeholders.of("player", name))))));
        cmd.addSub(SubCommand.of("divorce").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            Link l = service.linkOf(p.getUniqueId()).orElse(null);
            if (l == null) {
                msg.send(p, "result.no-partner");
                return;
            }
            if (ctx.size() > 0 && ctx.arg(0).equalsIgnoreCase("confirm")) {
                service.divorce(p).thenAccept(r -> main(plugin, () -> msg.send(p, r == RelService.Result.OK ? "info.you-ended" : "result." + PartnerMenu.name(r))));
                return;
            }
            ConfirmMenu.builder(plugin).question(msg.text("confirm.divorce", "End the relationship?", p)).placeholders(Placeholders.of("player", l.otherName(p.getUniqueId())))
                    .onConfirm(who -> service.divorce(who).thenAccept(r -> main(plugin, () -> msg.send(who, r == RelService.Result.OK ? "info.you-ended" : "result." + PartnerMenu.name(r)))))
                    .open(p);
        }).completes((s, args) -> args.length == 1 ? List.of("confirm") : List.of()));
        cmd.addSub(SubCommand.of("home").playerOnly().executes(ctx -> service.goHome(ctx.player()).thenAccept(r -> reportOk(plugin, ctx.player(), r))));
        cmd.addSub(SubCommand.of("sethome").playerOnly().minArgs(1).executes(ctx -> service.setHome(ctx.player(), ctx.arg(0)).thenAccept(r ->
                main(plugin, () -> msg.send(ctx.player(), r == RelService.Result.OK ? "info.home-set" : "result." + PartnerMenu.name(r), Placeholders.of("home", ctx.arg(0)))))));
        cmd.addSub(SubCommand.of("tp").playerOnly().executes(ctx -> service.teleportToPartner(ctx.player()).thenAccept(r -> reportOk(plugin, ctx.player(), r))));
        cmd.addSub(SubCommand.of("kiss").playerOnly().executes(ctx -> msg.send(ctx.player(), "result." + PartnerMenu.name(service.kiss(ctx.player())))));
        cmd.addSub(SubCommand.of("toggle").playerOnly().executes(ctx -> service.toggleTeleport(ctx.player()).thenAccept(on -> main(plugin, () ->
                msg.send(ctx.player(), on ? "info.tp-on" : "info.tp-off")))));
        cmd.addSub(SubCommand.of("info").playerOnly().executes(ctx -> {
            Link l = service.linkOf(ctx.player().getUniqueId()).orElse(null);
            if (l == null) {
                msg.send(ctx.player(), "result.no-partner");
                return;
            }
            msg.send(ctx.player(), "info.info", Placeholders.of("player", l.otherName(ctx.player().getUniqueId()), "home", l.homeName() == null ? "-" : l.homeName()));
        }));
        cmd.addSub(SubCommand.of("proposals").playerOnly().executes(ctx -> new ProposalsMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("reload").permission("nexusrelationships.admin").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private interface Action {
        CompletableFuture<?> run(CommandContext ctx, UUID id, String name);
    }

    private static SubCommand target(String name, NexusRelationships plugin, Action action) {
        return SubCommand.of(name).playerOnly().minArgs(1).executes(ctx ->
                PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, n) -> action.run(ctx, uuid, n)))
                .completes((s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
    }

    private static void report(NexusRelationships plugin, Player p, RelService.Result r, String name) {
        main(plugin, () -> plugin.messages().send(p, "result." + PartnerMenu.name(r), Placeholders.of("player", name)));
    }

    private static void reportOk(NexusRelationships plugin, Player p, RelService.Result r) {
        if (r != RelService.Result.OK) {
            main(plugin, () -> plugin.messages().send(p, "result." + PartnerMenu.name(r)));
        }
    }

    private static void main(NexusRelationships plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
