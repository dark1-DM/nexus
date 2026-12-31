package dev.nexus.guilds.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildRank;
import dev.nexus.guilds.GuildResult;
import dev.nexus.guilds.GuildService;
import dev.nexus.guilds.GuildVaultAccess;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.guilds.menu.GuildMenus;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/** Registers /guild and /gc (guild chat). Names and aliases come from config.yml under {@code commands}. */
public final class GuildCommands {

    private GuildCommands() {
    }

    public static void registerAll(NexusGuilds plugin) {
        NexusAPI nexus = plugin.nexus();
        nexus.commands().register(guild(plugin));
        nexus.commands().register(guildChat(plugin));
    }

    static boolean report(NexusGuilds plugin, CommandSender sender, GuildResult result, Placeholders ph) {
        if (!result.success()) {
            plugin.messages().send(sender, result.messageKey(), ph);
            if (sender instanceof Player p) {
                plugin.nexus().sounds().play(p, "error");
            }
        }
        return result.success();
    }

    static void reportLater(NexusGuilds plugin, Player player, CompletableFuture<GuildResult> future, String successKey, Placeholders ph) {
        future.thenAccept(result -> onMain(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            if (report(plugin, player, result, ph) && successKey != null) {
                plugin.messages().send(player, successKey, ph);
            }
        }));
    }

    /** Runs on the main thread: at once when already there, otherwise at the next tick. */
    static void onMain(NexusGuilds plugin, Runnable task) {
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    /** Finds the member of the sender's guild with the given name. */
    private static void withMember(NexusGuilds plugin, CommandContext ctx, String name, BiConsumer<Guild, Guild.Member> action) {
        Optional<Guild> guild = plugin.guilds().guildOf(ctx.player().getUniqueId());
        if (guild.isEmpty()) {
            report(plugin, ctx.player(), GuildResult.NOT_IN_GUILD, Placeholders.create());
            return;
        }
        guild.get().members().stream().filter(m -> m.name().equalsIgnoreCase(name)).findFirst().ifPresentOrElse(
                m -> action.accept(guild.get(), m),
                () -> report(plugin, ctx.player(), GuildResult.NOT_MEMBER, Placeholders.of("player", name)));
    }

    static NexusCommand guild(NexusGuilds plugin) {
        NexusAPI nexus = plugin.nexus();
        GuildService guilds = plugin.guilds();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "guild", "guild", List.of("g", "guilds"),
                "nexusguilds.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                GuildMenus.openMain(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly().executes(ctx -> GuildMenus.openMain(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("create").aliases("new").permission("nexusguilds.command.create").playerOnly().minArgs(2)
                .executes(ctx -> reportLater(plugin, ctx.player(), guilds.create(ctx.player(), ctx.arg(0), ctx.arg(1)), null,
                        Placeholders.of("cost", guilds.formatMoney(guilds.settings().createCost())))));
        cmd.addSub(SubCommand.of("invite").permission("nexusguilds.use").playerOnly().minArgs(1).executes(ctx -> {
            Optional<Player> target = ctx.onlinePlayerArg(0);
            if (target.isEmpty()) {
                nexus.coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            report(plugin, ctx.player(), guilds.invite(ctx.player(), target.get()), Placeholders.of("player", target.get().getName()));
        }).completes((sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("accept").aliases("yes").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.accept(ctx.player(), ctx.size() > 0 ? ctx.arg(0) : null), Placeholders.create()))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? guilds.invitesOf(p.getUniqueId()).stream()
                        .map(GuildService.Invite::guildName).toList() : List.of()));
        cmd.addSub(SubCommand.of("deny").aliases("decline").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.deny(ctx.player(), ctx.size() > 0 ? ctx.arg(0) : null), Placeholders.create()))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? guilds.invitesOf(p.getUniqueId()).stream()
                        .map(GuildService.Invite::guildName).toList() : List.of()));
        cmd.addSub(SubCommand.of("join").permission("nexusguilds.command.join").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx.player(), guilds.joinOpen(ctx.player(), ctx.arg(0)), Placeholders.of("guild", ctx.arg(0))))
                .completes((sender, args) -> args.length == 1 ? guilds.guilds().stream().filter(Guild::open).map(Guild::name).toList() : List.of()));
        cmd.addSub(SubCommand.of("leave").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.leave(ctx.player()), Placeholders.create())));
        cmd.addSub(SubCommand.of("kick").permission("nexusguilds.use").playerOnly().minArgs(1)
                .executes(ctx -> withMember(plugin, ctx, ctx.arg(0), (g, m) ->
                        report(plugin, ctx.player(), guilds.kick(ctx.player(), m.id()), Placeholders.of("player", m.name()))))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(guilds, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("promote").permission("nexusguilds.use").playerOnly().minArgs(1)
                .executes(ctx -> withMember(plugin, ctx, ctx.arg(0), (g, m) ->
                        report(plugin, ctx.player(), guilds.setRank(ctx.player(), m.id(), GuildRank.OFFICER), Placeholders.of("player", m.name()))))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(guilds, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("demote").permission("nexusguilds.use").playerOnly().minArgs(1)
                .executes(ctx -> withMember(plugin, ctx, ctx.arg(0), (g, m) ->
                        report(plugin, ctx.player(), guilds.setRank(ctx.player(), m.id(), GuildRank.MEMBER), Placeholders.of("player", m.name()))))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(guilds, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("transfer").aliases("leader").permission("nexusguilds.use").playerOnly().minArgs(1)
                .executes(ctx -> withMember(plugin, ctx, ctx.arg(0), (g, m) ->
                        report(plugin, ctx.player(), guilds.transfer(ctx.player(), m.id()), Placeholders.of("player", m.name()))))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? memberNames(guilds, p, args[0]) : List.of()));
        cmd.addSub(SubCommand.of("disband").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.disband(ctx.player()), Placeholders.create())));
        cmd.addSub(SubCommand.of("rename").permission("nexusguilds.use").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx.player(), guilds.rename(ctx.player(), ctx.arg(0)),
                        Placeholders.of("cost", guilds.formatMoney(guilds.settings().renameCost())))));
        cmd.addSub(SubCommand.of("tag").permission("nexusguilds.use").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx.player(), guilds.setTag(ctx.player(), ctx.arg(0)),
                        Placeholders.of("cost", guilds.formatMoney(guilds.settings().setTagCost())))));
        cmd.addSub(SubCommand.of("description").aliases("desc").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.setDescription(ctx.player(), ctx.joined(0)), Placeholders.create())));
        cmd.addSub(SubCommand.of("motd").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.setMotd(ctx.player(), ctx.joined(0)), Placeholders.create())));
        cmd.addSub(SubCommand.of("open").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.setOpen(ctx.player(), true), Placeholders.create())));
        cmd.addSub(SubCommand.of("close").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.setOpen(ctx.player(), false), Placeholders.create())));
        cmd.addSub(SubCommand.of("friendlyfire").aliases("ff").permission("nexusguilds.use").playerOnly().minArgs(1).executes(ctx -> {
            String v = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (!List.of("on", "off").contains(v)) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("friendlyfire").orElseThrow());
                return;
            }
            report(plugin, ctx.player(), guilds.setFriendlyFire(ctx.player(), v.equals("on")), Placeholders.create());
        }).completes((sender, args) -> args.length == 1 ? List.of("on", "off") : List.of()));
        cmd.addSub(SubCommand.of("sethome").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> report(plugin, ctx.player(), guilds.setHome(ctx.player()), Placeholders.create())));
        cmd.addSub(SubCommand.of("home").permission("nexusguilds.command.home").playerOnly()
                .executes(ctx -> reportLater(plugin, ctx.player(), guilds.teleportHome(ctx.player()), null, Placeholders.create())));
        cmd.addSub(SubCommand.of("vault").permission("nexusguilds.use").playerOnly().executes(ctx -> {
            var vaults = plugin.getServer().getServicesManager().load(GuildVaultAccess.class);
            if (vaults == null) {
                msg.send(ctx.player(), "error.no-vaults");
                return;
            }
            vaults.open(ctx.player(), ctx.size() == 0 ? 1 : ctx.intArg(0, 1, 1000).orElse(0));
        }));
        cmd.addSub(SubCommand.of("deposit").permission("nexusguilds.use").playerOnly().minArgs(1).executes(ctx -> {
            var amount = ctx.doubleArg(0, 0.01, 1_000_000_000d);
            if (amount.isEmpty()) {
                report(plugin, ctx.player(), GuildResult.INVALID_AMOUNT, Placeholders.create());
                return;
            }
            reportLater(plugin, ctx.player(), guilds.deposit(ctx.player(), amount.getAsDouble()), null, Placeholders.create());
        }));
        cmd.addSub(SubCommand.of("withdraw").permission("nexusguilds.use").playerOnly().minArgs(1).executes(ctx -> {
            var amount = ctx.doubleArg(0, 0.01, 1_000_000_000d);
            if (amount.isEmpty()) {
                report(plugin, ctx.player(), GuildResult.INVALID_AMOUNT, Placeholders.create());
                return;
            }
            reportLater(plugin, ctx.player(), guilds.withdraw(ctx.player(), amount.getAsDouble()), null, Placeholders.create());
        }));
        cmd.addSub(SubCommand.of("balance").aliases("bank").permission("nexusguilds.use").playerOnly().executes(ctx ->
                guilds.guildOf(ctx.player().getUniqueId()).ifPresentOrElse(
                        g -> msg.send(ctx.player(), "bank.balance", Placeholders.of("balance", guilds.formatMoney(g.bank()), "guild", g.name())),
                        () -> report(plugin, ctx.player(), GuildResult.NOT_IN_GUILD, Placeholders.create()))));
        cmd.addSub(SubCommand.of("upgrade").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> reportLater(plugin, ctx.player(), guilds.upgrade(ctx.player()), null, Placeholders.create())));
        cmd.addSub(SubCommand.of("chat").aliases("c").permission("nexusguilds.command.chat").playerOnly().executes(ctx -> {
            if (ctx.size() == 0) {
                report(plugin, ctx.player(), guilds.toggleChat(ctx.player()), Placeholders.create());
            } else {
                report(plugin, ctx.player(), guilds.chat(ctx.player(), ctx.joined(0)), Placeholders.create());
            }
        }));
        cmd.addSub(SubCommand.of("info").aliases("show").permission("nexusguilds.use").executes(ctx -> {
            Optional<Guild> guild;
            if (ctx.size() > 0) {
                guild = guilds.byName(ctx.arg(0));
                if (guild.isEmpty()) {
                    guild = guilds.guilds().stream().filter(g -> g.tag().equalsIgnoreCase(ctx.arg(0))).findFirst();
                }
            } else if (ctx.isPlayer()) {
                guild = guilds.guildOf(ctx.player().getUniqueId());
            } else {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("info").orElseThrow());
                return;
            }
            if (guild.isEmpty()) {
                msg.send(ctx.sender(), ctx.size() > 0 ? "error.guild-not-found" : "error.not-in-guild");
                return;
            }
            sendInfo(plugin, ctx.sender(), guild.get());
        }).completes((sender, args) -> args.length == 1 ? guilds.guilds().stream().map(Guild::name).toList() : List.of()));
        cmd.addSub(SubCommand.of("members").permission("nexusguilds.use").executes(ctx -> {
            Optional<Guild> guild = ctx.size() > 0 ? guilds.byName(ctx.arg(0))
                    : ctx.isPlayer() ? guilds.guildOf(ctx.player().getUniqueId()) : Optional.empty();
            if (guild.isEmpty()) {
                msg.send(ctx.sender(), "error.guild-not-found");
                return;
            }
            for (Guild.Member m : guild.get().members()) {
                msg.send(ctx.sender(), "info.member", Placeholders.of("player", m.name(), "rank", m.rank().id(),
                        "status", plugin.getServer().getPlayer(m.id()) != null ? "online" : "offline"));
            }
        }));
        cmd.addSub(SubCommand.of("list").permission("nexusguilds.use").executes(ctx -> {
            var top = guilds.top(GuildService.TopOrder.MEMBERS);
            msg.send(ctx.sender(), "info.list-header", Placeholders.of("count", guilds.guilds().size()));
            for (Guild g : top.subList(0, Math.min(10, top.size()))) {
                msg.send(ctx.sender(), "info.list-entry", Placeholders.create().add("guild", g.name()).add("tag", g.tag())
                        .add("leader", g.leaderName()).add("size", g.size()).add("max", guilds.maxMembers(g)).add("level", g.level()));
            }
        }));
        cmd.addSub(SubCommand.of("top").aliases("ranking").permission("nexusguilds.use").executes(ctx -> {
            if (ctx.isPlayer()) {
                GuildMenus.openTop(plugin, ctx.player());
                return;
            }
            var top = guilds.top(GuildService.TopOrder.MEMBERS);
            top.subList(0, Math.min(10, top.size())).forEach(g -> msg.send(ctx.sender(), "info.list-entry", Placeholders.create()
                    .add("guild", g.name()).add("tag", g.tag()).add("leader", g.leaderName()).add("size", g.size())
                    .add("max", guilds.maxMembers(g)).add("level", g.level())));
        }));
        cmd.addSub(SubCommand.of("invites").permission("nexusguilds.use").playerOnly()
                .executes(ctx -> GuildMenus.openInvites(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("history").aliases("log").permission("nexusguilds.use").playerOnly().executes(ctx ->
                guilds.guildOf(ctx.player().getUniqueId()).ifPresentOrElse(g -> {
                    if (!guilds.can(g, ctx.player().getUniqueId(), dev.nexus.guilds.GuildAction.BANK_WITHDRAW)) {
                        report(plugin, ctx.player(), GuildResult.NO_PERMISSION, Placeholders.create());
                        return;
                    }
                    guilds.repository().recentLog(g.id(), guilds.settings().logSize()).thenAccept(entries ->
                            plugin.getServer().getScheduler().runTask(plugin, () -> {
                                msg.send(ctx.player(), "info.history-header", Placeholders.of("guild", g.name()));
                                java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
                                entries.forEach(e -> msg.send(ctx.player(), "info.history-entry", Placeholders.create()
                                        .add("time", fmt.format(new java.util.Date(e.at()))).add("player", e.actor()).add("text", e.text())));
                            }));
                }, () -> report(plugin, ctx.player(), GuildResult.NOT_IN_GUILD, Placeholders.create()))));
        cmd.addSub(SubCommand.of("spy").permission("nexusguilds.admin.spy").playerOnly()
                .executes(ctx -> msg.send(ctx.player(), guilds.toggleSpy(ctx.player().getUniqueId()) ? "chat.spy-on" : "chat.spy-off")));
        cmd.addSub(SubCommand.of("forcedisband").permission("nexusguilds.admin.disband").minArgs(1).executes(ctx ->
                guilds.byName(ctx.arg(0)).ifPresentOrElse(g -> {
                    guilds.forceDisband(g);
                    nexus.audit().record(ctx.sender(), plugin, "guild.forcedisband", g.name(), "");
                    msg.send(ctx.sender(), "info.force-disbanded", Placeholders.of("guild", g.name()));
                }, () -> msg.send(ctx.sender(), "error.guild-not-found")))
                .completes((sender, args) -> args.length == 1 ? guilds.guilds().stream().map(Guild::name).toList() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusguilds.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        return cmd;
    }

    private static void sendInfo(NexusGuilds plugin, CommandSender sender, Guild guild) {
        GuildService guilds = plugin.guilds();
        MessageBundle msg = plugin.messages();
        msg.send(sender, "info.header", Placeholders.create().add("guild", guild.name()).add("tag", guild.tag())
                .add("leader", guild.leaderName()));
        msg.send(sender, "info.details", Placeholders.create().add("level", guild.level()).add("size", guild.size())
                .add("max", guilds.maxMembers(guild)).add("bank", guilds.formatMoney(guild.bank()))
                .add("open", guild.open() ? "yes" : "no").add("ff", guild.friendlyFire() ? "on" : "off")
                .add("online", guilds.onlineMembers(guild).size()));
        if (!guild.description().isBlank()) {
            msg.send(sender, "info.description", Placeholders.of("text", guild.description()));
        }
    }

    private static List<String> memberNames(GuildService guilds, Player p, String typed) {
        return guilds.guildOf(p.getUniqueId()).map(g -> g.members().stream().map(Guild.Member::name)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))).toList()).orElse(List.of());
    }

    static NexusCommand guildChat(NexusGuilds plugin) {
        NexusAPI nexus = plugin.nexus();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "guildchat", "gc", List.of("guildchat"),
                "nexusguilds.command.chat", plugin.messages());
        if (cmd == null) {
            return null;
        }
        java.util.function.Consumer<CommandContext> send = ctx -> {
            if (!ctx.isPlayer()) {
                nexus.coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            if (ctx.size() == 0) {
                report(plugin, ctx.player(), plugin.guilds().toggleChat(ctx.player()), Placeholders.create());
            } else {
                report(plugin, ctx.player(), plugin.guilds().chat(ctx.player(), ctx.joined(0)), Placeholders.create());
            }
        };
        cmd.defaultAction(send);
        cmd.fallback(send, (sender, args) -> List.of());
        return cmd;
    }
}
