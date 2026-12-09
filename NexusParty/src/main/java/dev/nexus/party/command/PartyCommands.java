package dev.nexus.party.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.party.NexusParty;
import dev.nexus.party.Party;
import dev.nexus.party.PartyResult;
import dev.nexus.party.PartyService;
import dev.nexus.party.menu.PartyMenus;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/** Registers /party and /pc (party chat). Names and aliases come from config.yml under {@code commands}. */
public final class PartyCommands {

    private PartyCommands() {
    }

    public static void registerAll(NexusParty plugin) {
        NexusAPI nexus = plugin.nexus();
        nexus.commands().register(party(plugin));
        nexus.commands().register(partyChat(plugin));
    }

    /** Sends the message of a failed result; returns whether it succeeded. */
    static boolean report(NexusParty plugin, CommandSender sender, PartyResult result, Placeholders ph) {
        if (!result.success()) {
            plugin.messages().send(sender, result.messageKey(), ph);
            if (sender instanceof Player p) {
                plugin.nexus().sounds().play(p, "error");
            }
        }
        return result.success();
    }

    static NexusCommand party(NexusParty plugin) {
        NexusAPI nexus = plugin.nexus();
        PartyService parties = plugin.parties();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "party", "party", List.of("nparty"),
                "nexusparty.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                PartyMenus.openMain(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly().executes(ctx -> PartyMenus.openMain(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("create").aliases("new").permission("nexusparty.command.create").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.create(ctx.player(), ctx.size() > 0 ? ctx.arg(0) : null),
                        Placeholders.create())));
        cmd.addSub(SubCommand.of("invite").aliases("add").permission("nexusparty.command.invite").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Optional<Player> target = ctx.onlinePlayerArg(0);
                    if (target.isEmpty()) {
                        nexus.coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                        return;
                    }
                    report(plugin, ctx.player(), parties.invite(ctx.player(), target.get()),
                            Placeholders.of("player", target.get().getName()));
                }).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("accept").aliases("yes").permission("nexusparty.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.accept(ctx.player(), ctx.size() > 0 ? ctx.arg(0) : null),
                        Placeholders.create()))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? inviters(parties, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("deny").aliases("decline", "no").permission("nexusparty.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.deny(ctx.player(), ctx.size() > 0 ? ctx.arg(0) : null),
                        Placeholders.create()))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? inviters(parties, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("join").permission("nexusparty.command.join").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx.player(), parties.joinOpen(ctx.player(), ctx.arg(0)),
                        Placeholders.of("player", ctx.arg(0)))).completes((sender, args) -> args.length == 1
                        ? parties.parties().stream().filter(Party::open).map(Party::leaderName)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList() : List.of()));
        cmd.addSub(SubCommand.of("leave").aliases("quit").permission("nexusparty.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.leave(ctx.player()), Placeholders.create())));
        cmd.addSub(SubCommand.of("kick").permission("nexusparty.use").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Optional<Party> party = parties.partyOf(ctx.player().getUniqueId());
                    if (party.isEmpty()) {
                        report(plugin, ctx.player(), PartyResult.NOT_IN_PARTY, Placeholders.create());
                        return;
                    }
                    party.get().members().stream().filter(m -> m.name().equalsIgnoreCase(ctx.arg(0))).findFirst().ifPresentOrElse(
                            m -> report(plugin, ctx.player(), parties.kick(ctx.player(), m.id(), m.name()),
                                    Placeholders.of("player", m.name())),
                            () -> report(plugin, ctx.player(), PartyResult.NOT_MEMBER, Placeholders.of("player", ctx.arg(0))));
                }).completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(parties, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("promote").aliases("leader", "transfer").permission("nexusparty.use").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Optional<Party> party = parties.partyOf(ctx.player().getUniqueId());
                    if (party.isEmpty()) {
                        report(plugin, ctx.player(), PartyResult.NOT_IN_PARTY, Placeholders.create());
                        return;
                    }
                    party.get().members().stream().filter(m -> m.name().equalsIgnoreCase(ctx.arg(0))).findFirst().ifPresentOrElse(
                            m -> report(plugin, ctx.player(), parties.promote(ctx.player(), m.id()), Placeholders.of("player", m.name())),
                            () -> report(plugin, ctx.player(), PartyResult.NOT_MEMBER, Placeholders.of("player", ctx.arg(0))));
                }).completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(parties, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("disband").aliases("delete").permission("nexusparty.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.disband(ctx.player()), Placeholders.create())));
        cmd.addSub(SubCommand.of("rename").permission("nexusparty.use").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx.player(), parties.rename(ctx.player(), ctx.arg(0)), Placeholders.create())));
        cmd.addSub(SubCommand.of("open").permission("nexusparty.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.setOpen(ctx.player(), true), Placeholders.create())));
        cmd.addSub(SubCommand.of("close").permission("nexusparty.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), parties.setOpen(ctx.player(), false), Placeholders.create())));
        cmd.addSub(SubCommand.of("friendlyfire").aliases("ff", "pvp").permission("nexusparty.use").playerOnly().minArgs(1)
                .executes(ctx -> {
                    String v = ctx.arg(0).toLowerCase(Locale.ROOT);
                    if (!List.of("on", "off").contains(v)) {
                        cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("friendlyfire").orElseThrow());
                        return;
                    }
                    report(plugin, ctx.player(), parties.setFriendlyFire(ctx.player(), v.equals("on")), Placeholders.create());
                }).completes((sender, args) -> args.length == 1 ? List.of("on", "off") : List.of()));
        cmd.addSub(SubCommand.of("invites").permission("nexusparty.use").playerOnly()
                .executes(ctx -> {
                    if (ctx.size() == 0) {
                        PartyMenus.openInvites(plugin, ctx.player());
                        return;
                    }
                    String v = ctx.arg(0).toLowerCase(Locale.ROOT);
                    if (v.equals("on") || v.equals("off")) {
                        parties.setInvitesDisabled(ctx.player().getUniqueId(), v.equals("off"));
                        msg.send(ctx.player(), v.equals("off") ? "party.invites-disabled" : "party.invites-enabled");
                    } else {
                        cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("invites").orElseThrow());
                    }
                }).completes((sender, args) -> args.length == 1 ? List.of("on", "off") : List.of()));
        cmd.addSub(SubCommand.of("chat").aliases("c").permission("nexusparty.command.chat").playerOnly()
                .executes(ctx -> {
                    if (ctx.size() == 0) {
                        report(plugin, ctx.player(), parties.toggleChat(ctx.player()), Placeholders.create());
                    } else {
                        report(plugin, ctx.player(), parties.chat(ctx.player(), ctx.joined(0)), Placeholders.create());
                    }
                }));
        cmd.addSub(SubCommand.of("tp").aliases("teleport", "go").permission("nexusparty.command.tp").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Optional<Party> party = parties.partyOf(ctx.player().getUniqueId());
                    if (party.isEmpty()) {
                        report(plugin, ctx.player(), PartyResult.NOT_IN_PARTY, Placeholders.create());
                        return;
                    }
                    party.get().members().stream().filter(m -> m.name().equalsIgnoreCase(ctx.arg(0))).findFirst().ifPresentOrElse(
                            m -> parties.teleportToMember(ctx.player(), m.id()),
                            () -> report(plugin, ctx.player(), PartyResult.NOT_MEMBER, Placeholders.of("player", ctx.arg(0))));
                }).completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(parties, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("info").aliases("show").permission("nexusparty.use")
                .executes(ctx -> {
                    Optional<Party> party;
                    if (ctx.size() > 0) {
                        party = parties.parties().stream().filter(p -> p.leaderName().equalsIgnoreCase(ctx.arg(0))
                                || p.members().stream().anyMatch(m -> m.name().equalsIgnoreCase(ctx.arg(0)))).findFirst();
                        if (party.isPresent() && !party.get().has(ctx.isPlayer() ? ctx.player().getUniqueId() : null)
                                && !nexus.permissions().has(ctx.sender(), "nexusparty.admin.info")) {
                            nexus.coreMessages().send(ctx.sender(), "general.no-permission");
                            return;
                        }
                    } else if (ctx.isPlayer()) {
                        party = parties.partyOf(ctx.player().getUniqueId());
                    } else {
                        cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("info").orElseThrow());
                        return;
                    }
                    if (party.isEmpty()) {
                        msg.send(ctx.sender(), ctx.size() > 0 ? "error.party-not-found" : "error.not-in-party");
                        return;
                    }
                    sendInfo(plugin, ctx.sender(), party.get());
                }));
        cmd.addSub(SubCommand.of("list").permission("nexusparty.admin.list").executes(ctx -> {
            List<Party> all = new ArrayList<>(parties.parties());
            msg.send(ctx.sender(), "info.list-header", Placeholders.of("count", all.size()));
            for (Party p : all) {
                msg.send(ctx.sender(), "info.list-entry", Placeholders.create().add("party", p.name()).add("leader", p.leaderName())
                        .add("size", p.size()).add("max", parties.maxSize(p)));
            }
        }));
        cmd.addSub(SubCommand.of("spy").permission("nexusparty.admin.spy").playerOnly()
                .executes(ctx -> msg.send(ctx.player(), parties.toggleSpy(ctx.player().getUniqueId()) ? "chat.spy-on" : "chat.spy-off")));
        cmd.addSub(SubCommand.of("forcedisband").permission("nexusparty.admin.disband").minArgs(1)
                .executes(ctx -> parties.parties().stream().filter(p -> p.leaderName().equalsIgnoreCase(ctx.arg(0))
                                || p.members().stream().anyMatch(m -> m.name().equalsIgnoreCase(ctx.arg(0)))).findFirst()
                        .ifPresentOrElse(p -> {
                            parties.forceDisband(p);
                            msg.send(ctx.sender(), "info.force-disbanded", Placeholders.of("party", p.name()));
                            nexus.audit().record(ctx.sender(), plugin, "party.forcedisband", p.name(), "");
                        }, () -> msg.send(ctx.sender(), "error.party-not-found"))));
        cmd.addSub(SubCommand.of("reload").permission("nexusparty.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        return cmd;
    }

    private static void sendInfo(NexusParty plugin, CommandSender sender, Party party) {
        PartyService parties = plugin.parties();
        MessageBundle msg = plugin.messages();
        msg.send(sender, "info.header", Placeholders.of("party", party.name(), "leader", party.leaderName()));
        msg.send(sender, "info.settings", Placeholders.create().add("size", party.size()).add("max", parties.maxSize(party))
                .add("open", party.open() ? "yes" : "no").add("ff", party.friendlyFire() ? "on" : "off"));
        for (Party.Member m : party.members()) {
            boolean online = plugin.getServer().getPlayer(m.id()) != null;
            msg.send(sender, "info.member", Placeholders.create().add("player", m.name())
                    .add("role", party.isLeader(m.id()) ? "leader" : "member")
                    .add("status", online ? "online" : "offline"));
        }
    }

    private static List<String> memberNames(PartyService parties, Player p, String typed) {
        return parties.partyOf(p.getUniqueId()).map(party -> party.members().stream().map(Party.Member::name)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))).collect(Collectors.toList()))
                .orElse(List.of());
    }

    private static List<String> inviters(PartyService parties, Player p, String typed) {
        return parties.invitesOf(p.getUniqueId()).stream().map(PartyService.Invite::fromName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))).toList();
    }

    static NexusCommand partyChat(NexusParty plugin) {
        NexusAPI nexus = plugin.nexus();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "partychat", "pc", List.of("partychat", "pchat"),
                "nexusparty.command.chat", plugin.messages());
        if (cmd == null) {
            return null;
        }
        java.util.function.Consumer<CommandContext> send = ctx -> {
            if (!ctx.isPlayer()) {
                nexus.coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            if (ctx.size() == 0) {
                report(plugin, ctx.player(), plugin.parties().toggleChat(ctx.player()), Placeholders.create());
            } else {
                report(plugin, ctx.player(), plugin.parties().chat(ctx.player(), ctx.joined(0)), Placeholders.create());
            }
        };
        cmd.defaultAction(send);
        cmd.fallback(send, (sender, args) -> List.of());
        return cmd;
    }
}
