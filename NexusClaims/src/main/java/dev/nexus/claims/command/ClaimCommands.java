package dev.nexus.claims.command;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimFlag;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.ClaimService;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.TrustLevel;
import dev.nexus.claims.menu.AdminClaimsMenu;
import dev.nexus.claims.menu.ClaimMapMenu;
import dev.nexus.claims.menu.ClaimMenu;
import dev.nexus.claims.menu.ClaimsMenu;
import dev.nexus.claims.menu.FlagsMenu;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Registers /claim (with sub-commands), /claims (menu), /unclaim, /trust and /untrust. Names and aliases are set in
 * config.yml under {@code commands.<id>}; each can be disabled.
 */
public final class ClaimCommands {

    private ClaimCommands() {
    }

    public static void registerAll(NexusClaims plugin) {
        plugin.nexus().commands().register(claim(plugin));
        plugin.nexus().commands().register(claimsMenu(plugin));
        plugin.nexus().commands().register(unclaim(plugin));
        plugin.nexus().commands().register(trust(plugin));
        plugin.nexus().commands().register(untrust(plugin));
    }

    // ---------------------------------------------------------------- /claim

    static NexusCommand claim(NexusClaims plugin) {
        ClaimService claims = plugin.claims();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "claim", "claim",
                List.of("land", "nclaim"), "nexusclaims.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                return;
            }
            String mode = plugin.settingsFile().getString("commands-behaviour.claim-without-arguments", "claim");
            if (mode.equalsIgnoreCase("menu")) {
                openMenu(plugin, ctx.player());
            } else if (plugin.nexus().permissions().has(ctx.player(), "nexusclaims.command.claim")) {
                claimHere(plugin, ctx.player());
            } else {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
            }
        });
        cmd.addSub(SubCommand.of("here").aliases("chunk", "this").permission("nexusclaims.command.claim").playerOnly()
                .executes(ctx -> claimHere(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("selection").aliases("worldedit", "we", "sel").permission("nexusclaims.command.selection")
                .playerOnly().executes(ctx -> claimSelection(plugin, ctx.player(),
                        ctx.size() >= 1 && ctx.arg(0).equalsIgnoreCase("confirm")))
                .completes((sender, args) -> args.length <= 1 ? List.of("confirm") : List.of()));
        cmd.addSub(SubCommand.of("radius").aliases("r").permission("nexusclaims.command.radius").playerOnly().minArgs(1)
                .executes(ctx -> claimRadius(plugin, ctx.player(), ctx.intArg(0, 1, 100).orElse(0),
                        ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("confirm")))
                .completes((sender, args) -> args.length <= 1 ? List.of("1", "2") : args.length == 2 ? List.of("confirm") : List.of()));
        cmd.addSub(SubCommand.of("tool").aliases("wand").permission("nexusclaims.command.tool").playerOnly()
                .executes(ctx -> plugin.easyClaim().giveTool(ctx.player())));
        cmd.addSub(SubCommand.of("auto").aliases("autoclaim").permission("nexusclaims.command.auto").playerOnly()
                .executes(ctx -> plugin.easyClaim().toggleWalking(ctx.player())));
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly().executes(ctx -> openMenu(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("map").permission("nexusclaims.command.map").playerOnly()
                .executes(ctx -> new ClaimMapMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("info").aliases("i").permission("nexusclaims.command.info").playerOnly()
                .executes(ctx -> sendInfo(plugin, ctx.player(), claims.claimAt(ctx.player().getLocation()))));
        cmd.addSub(SubCommand.of("list").permission("nexusclaims.command.list").executes(ctx -> {
            if (ctx.size() >= 1) {
                if (!plugin.nexus().permissions().has(ctx.sender(), "nexusclaims.admin.others")) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> sendList(plugin, ctx.sender(), uuid, name));
            } else if (ctx.isPlayer()) {
                sendList(plugin, ctx.sender(), ctx.player().getUniqueId(), ctx.player().getName());
            } else {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.subCommands().stream()
                        .filter(s -> s.name().equals("list")).findFirst().orElseThrow());
            }
        }).completes(onlinePlayersIf(plugin, "nexusclaims.admin.others")));
        cmd.addSub(SubCommand.of("unclaim").aliases("abandon").permission("nexusclaims.command.unclaim").playerOnly()
                .executes(ctx -> unclaimHere(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("delete").aliases("remove").permission("nexusclaims.command.delete").playerOnly()
                .executes(ctx -> {
                    Claim c = ctx.size() >= 1 ? claims.findOwned(ctx.player().getUniqueId(), ctx.joined(0))
                            : claims.claimAt(ctx.player().getLocation());
                    if (c == null) {
                        error(plugin, ctx.player(), ctx.size() >= 1 ? "error.unknown-claim" : "error.not-claimed",
                                Placeholders.of("claim", ctx.size() >= 1 ? ctx.joined(0) : ""));
                        return;
                    }
                    confirmDelete(plugin, ctx.player(), c, null);
                }).completes(ownClaimNames(plugin)));
        cmd.addSub(SubCommand.of("rename").permission("nexusclaims.command.rename").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Claim c = here(plugin, ctx.player());
                    if (c != null) {
                        report(plugin, ctx.player(), claims.rename(ctx.player(), c, ctx.joined(0)), c,
                                Placeholders.of("name", ctx.joined(0)));
                    }
                }));
        cmd.addSub(SubCommand.of("trust").aliases("add").permission("nexusclaims.command.trust").playerOnly().minArgs(1)
                .executes(ctx -> trustCommand(plugin, ctx, 0))
                .completes(trustCompleter(plugin)));
        cmd.addSub(SubCommand.of("untrust").aliases("kick").permission("nexusclaims.command.trust").playerOnly().minArgs(1)
                .executes(ctx -> untrustCommand(plugin, ctx, 0))
                .completes(memberCompleter(plugin)));
        cmd.addSub(SubCommand.of("flag").aliases("flags").permission("nexusclaims.command.flags").playerOnly()
                .executes(ctx -> flagCommand(plugin, ctx))
                .completes((sender, args) -> args.length == 1
                        ? Arrays.stream(ClaimFlag.values()).map(ClaimFlag::id).toList()
                        : args.length == 2 ? List.of("true", "false") : List.of()));
        cmd.addSub(SubCommand.of("show").aliases("border", "visualize").permission("nexusclaims.command.show").playerOnly()
                .executes(ctx -> {
                    plugin.visualizer().show(ctx.player());
                    msg.send(ctx.player(), "claim.showing", Placeholders.of("seconds", claims.settings().showSeconds()));
                }));
        cmd.addSub(SubCommand.of("bypass").permission(ClaimService.ADMIN_BYPASS).playerOnly().executes(ctx -> {
            boolean on = claims.toggleBypass(ctx.player());
            msg.send(ctx.player(), on ? "admin.bypass-on" : "admin.bypass-off");
        }));
        cmd.addSub(SubCommand.of("admin").aliases("server").permission(ClaimService.ADMIN_SERVER).playerOnly()
                .executes(ctx -> {
                    Player p = ctx.player();
                    ChunkPos pos = ChunkPos.of(p.getLocation());
                    ClaimResult r = claims.claimForServer(p, pos);
                    report(plugin, p, r, claims.claimAt(pos), Placeholders.create());
                }));
        cmd.addSub(SubCommand.of("upkeep").playerOnly().executes(ctx -> {
            var up = plugin.upkeep();
            var id = ctx.player().getUniqueId();
            if (!up.settings().active() || up.billableChunks(id) == 0) {
                plugin.messages().send(ctx.player(), "upkeep.none", Placeholders.of("free", up.settings().freeChunks()));
                return;
            }
            plugin.messages().send(ctx.player(), "upkeep.info", Placeholders.create()
                    .add("cost", plugin.nexus().economy().format(up.dailyCost(id))).add("billable", up.billableChunks(id))
                    .add("free", up.settings().freeChunks())
                    .add("due", plugin.nexus().time().formatMillis(Math.max(0, up.untilDue(id, System.currentTimeMillis()))))
                    .add("overdue", up.overdueDays(id)));
        }));
        cmd.addSub(SubCommand.of("blocks").aliases("chunks", "limit").executes(ctx -> {
            if (ctx.size() >= 1) {
                if (!plugin.nexus().permissions().has(ctx.sender(), "nexusclaims.admin.others")) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> sendBlocks(plugin, ctx.sender(), uuid, name));
            } else if (requirePlayer(plugin, ctx)) {
                sendBlocks(plugin, ctx.sender(), ctx.player().getUniqueId(), ctx.player().getName());
            }
        }).completes(onlinePlayersIf(plugin, "nexusclaims.admin.others")));
        cmd.addSub(SubCommand.of("buy").aliases("buychunks", "buyblocks").permission("nexusclaims.command.buy").playerOnly()
                .minArgs(1).executes(ctx -> {
                    var n = ctx.intArg(0, 1, 10_000);
                    if (n.isEmpty()) {
                        return;
                    }
                    Player p = ctx.player();
                    int amount = n.getAsInt();
                    double price = plugin.settingsFile().getDouble("claim-blocks.buy-price", 0) * amount;
                    claims.buyChunks(p, amount).thenAccept(r -> {
                        Placeholders ph = Placeholders.create().add("amount", amount)
                                .add("price", plugin.nexus().economy().format(price))
                                .add("max", plugin.settingsFile().getInt("claim-blocks.max-bought", 0))
                                .add("limit", claims.limitText(claims.chunkLimit(p)));
                        String key = "blocks.buy-" + r.name().toLowerCase(Locale.ROOT).replace('_', '-');
                        msg.send(p, key, ph);
                        plugin.nexus().sounds().play(p, plugin.settingsFile().getString(
                                r == ClaimService.BuyResult.BOUGHT ? "sounds.success" : "sounds.error", "error"));
                    });
                }).completes((sender, args) -> args.length == 1 ? List.of("1", "4", "16") : List.of()));
        SubclaimCommands.register(plugin, cmd);
        cmd.addSub(SubCommand.of("shop").aliases("blockshop", "store").permission("nexusclaims.command.buy").playerOnly()
                .executes(ctx -> new dev.nexus.claims.menu.ClaimShopMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("bonus").permission("nexusclaims.admin.bonus").minArgs(3).executes(ctx -> {
            String op = ctx.arg(1).toLowerCase(Locale.ROOT);
            if (!op.equals("add") && !op.equals("take") && !op.equals("set")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.subCommands().stream()
                        .filter(sc -> sc.name().equals("bonus")).findFirst().orElseThrow());
                return;
            }
            var n = ctx.intArg(2, 0, 1_000_000);
            if (n.isEmpty()) {
                return;
            }
            int amount = op.equals("take") ? -n.getAsInt() : n.getAsInt();
            withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> claims.changeBonus(uuid, amount, op.equals("set"))
                    .whenComplete((e, error) -> {
                        if (error != null) {
                            msg.send(ctx.sender(), "error.database");
                            return;
                        }
                        plugin.nexus().audit().record(ctx.sender(), plugin, "claims.bonus", name, op + " " + n.getAsInt() + " -> " + e[0]);
                        msg.send(ctx.sender(), "blocks.bonus-changed", Placeholders.create().add("player", name).add("bonus", e[0]));
                    }));
        }).completes((sender, args) -> args.length == 1 ? onlinePlayersIf(plugin, "nexusclaims.admin.bonus").apply(sender, args)
                : args.length == 2 ? List.of("add", "take", "set") : List.of()));
        cmd.addSub(SubCommand.of("transfer").aliases("give").permission("nexusclaims.command.transfer").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Claim c = ctx.size() >= 2 ? claims.findOwned(ctx.player().getUniqueId(), ctx.joined(1))
                            : claims.claimAt(ctx.player().getLocation());
                    if (c == null) {
                        error(plugin, ctx.player(), ctx.size() >= 2 ? "error.unknown-claim" : "error.not-claimed",
                                Placeholders.of("claim", ctx.size() >= 2 ? ctx.joined(1) : ""));
                        return;
                    }
                    askTransfer(plugin, ctx.player(), c, ctx.arg(0), null);
                }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("all").aliases("everyone", "staff").permission(AdminClaimsMenu.PERMISSION).playerOnly()
                .executes(ctx -> {
                    if (ctx.size() == 0) {
                        new AdminClaimsMenu(plugin, null, null).open(ctx.player());
                    } else {
                        withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> new AdminClaimsMenu(plugin, uuid, name).open(ctx.player()));
                    }
                }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("tp").aliases("teleport").permission(AdminClaimsMenu.TELEPORT).playerOnly().minArgs(1)
                .executes(ctx -> {
                    Claim c = claims.byId(ctx.arg(0));
                    if (c == null) {
                        error(plugin, ctx.player(), "error.unknown-claim", Placeholders.of("claim", ctx.arg(0)));
                        return;
                    }
                    AdminClaimsMenu.teleport(plugin, ctx.player(), c);
                }));
        cmd.addSub(SubCommand.of("import").permission("nexusclaims.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("griefprevention") && !ctx.arg(0).equalsIgnoreCase("gp")) {
                msg.send(ctx.sender(), "import.unknown-source", Placeholders.of("source", ctx.arg(0)));
                return;
            }
            boolean confirm = ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("confirm");
            importGriefPrevention(plugin, ctx.sender(), confirm);
        }).completes((sender, args) -> args.length == 1 ? List.of("griefprevention") : args.length == 2 ? List.of("confirm") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusclaims.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "admin.reloaded");
        }));
        return cmd;
    }

    static NexusCommand claimsMenu(NexusClaims plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "claims", "claims",
                List.of("lands"), "nexusclaims.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                openMenu(plugin, ctx.player());
            }
        });
        return cmd;
    }

    static NexusCommand unclaim(NexusClaims plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "unclaim", "unclaim",
                List.of("abandonclaim"), "nexusclaims.command.unclaim", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                unclaimHere(plugin, ctx.player());
            }
        });
        return cmd;
    }

    static NexusCommand trust(NexusClaims plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "trust", "trust",
                List.of(), "nexusclaims.command.trust", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "command.trust-usage", Placeholders.of("label", ctx.label())));
        cmd.fallback(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                trustCommand(plugin, ctx, 0);
            }
        }, trustCompleter(plugin));
        return cmd;
    }

    static NexusCommand untrust(NexusClaims plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "untrust", "untrust",
                List.of(), "nexusclaims.command.trust", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "command.untrust-usage", Placeholders.of("label", ctx.label())));
        cmd.fallback(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                untrustCommand(plugin, ctx, 0);
            }
        }, memberCompleter(plugin));
        return cmd;
    }

    // ---------------------------------------------------------------- shared actions (also used by menus)

    public static void openMenu(NexusClaims plugin, Player player) {
        new ClaimsMenu(plugin, player.getUniqueId(), player.getName()).open(player);
    }

    public static void claimHere(NexusClaims plugin, Player player) {
        claimChunk(plugin, player, ChunkPos.of(player.getLocation()));
    }

    public static ClaimResult claimChunk(NexusClaims plugin, Player player, ChunkPos pos) {
        ClaimService claims = plugin.claims();
        ClaimResult r = claims.claim(player, pos);
        Claim c = claims.claimAt(pos);
        report(plugin, player, r, c, Placeholders.create());
        if (r.success() && claims.settings().costPerChunk() > 0) {
            plugin.messages().send(player, "claim.paid", Placeholders.of("cost",
                    plugin.nexus().economy().format(claims.settings().costPerChunk())));
        }
        return r;
    }

    /** /claim selection [confirm]: claims every chunk touched by the player's WorldEdit selection, all or nothing. */
    public static void claimSelection(NexusClaims plugin, Player player, boolean confirm) {
        if (!plugin.settingsFile().getBoolean("worldedit.enabled", true)
                || !dev.nexus.claims.hook.WorldEditSelection.available(plugin.getServer())
                || !plugin.nexus().integrations().isActive("WorldEdit")) {
            error(plugin, player, "selection.no-worldedit", Placeholders.create());
            return;
        }
        var area = dev.nexus.claims.hook.WorldEditSelection.of(player);
        if (area.problem() != null) {
            error(plugin, player, "selection.none", Placeholders.create());
            return;
        }
        int max = plugin.settingsFile().getInt("worldedit.max-chunks", 64);
        if (area.chunkCount() > max) {
            error(plugin, player, "selection.too-big", Placeholders.of("chunks", area.chunkCount(), "max", max));
            return;
        }
        claimChunks(plugin, player, area.chunks(), confirm, "selection.preview", Placeholders.create().add("world", area.world().getName()));
    }

    /** /claim radius <n> [confirm]: claims the square of chunks around the player, all or nothing. */
    static void claimRadius(NexusClaims plugin, Player player, int radius, boolean confirm) {
        int max = plugin.settingsFile().getInt("radius.max", 3);
        if (!plugin.settingsFile().getBoolean("radius.enabled", true) || max < 1) {
            error(plugin, player, "radius.disabled", Placeholders.create());
            return;
        }
        if (radius < 1 || radius > max) {
            error(plugin, player, "radius.bad", Placeholders.of("max", max));
            return;
        }
        ChunkPos center = ChunkPos.of(player.getLocation());
        List<ChunkPos> chunks = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                chunks.add(center.offset(x, z));
            }
        }
        claimChunks(plugin, player, chunks, confirm, "radius.preview", Placeholders.create().add("radius", radius));
    }

    private static void claimChunks(NexusClaims plugin, Player player, List<ChunkPos> chunks, boolean confirm, String previewKey,
                                    Placeholders more) {
        ClaimService claims = plugin.claims();
        var check = confirm ? claims.claimArea(player, chunks) : claims.checkArea(player, chunks);
        Placeholders ph = Placeholders.create()
                .add("chunks", chunks.size())
                .add("new", check.toClaim().size())
                .add("yours", check.alreadyYours())
                .add("price", plugin.nexus().economy().format(check.cost()))
                .addAll(more);
        if (check.problem() != null) {
            Claim at = check.problemAt() == null ? null : claims.claimAt(check.problemAt());
            Placeholders extra = Placeholders.create();
            if (at != null) {
                extra.add("owner", plugin.ownerName(at));
            }
            if (check.problem() == ClaimResult.NOT_ENOUGH_MONEY) {
                extra.add("cost", plugin.nexus().economy().format(check.cost()));
            }
            if (check.problemAt() != null) {
                plugin.messages().send(player, "selection.blocked-at", Placeholders.create().addAll(ph)
                        .add("x", check.problemAt().x() << 4).add("z", check.problemAt().z() << 4));
            }
            report(plugin, player, check.problem(), at, extra);
            return;
        }
        if (check.toClaim().isEmpty()) {
            error(plugin, player, "selection.nothing-new", ph);
            return;
        }
        if (!confirm) {
            plugin.messages().send(player, previewKey, ph);
            return;
        }
        Claim c = claims.claimAt(check.toClaim().getFirst());
        plugin.messages().send(player, "selection.claimed", Placeholders.create().addAll(ph).add("claim", c == null ? "" : c.name())
                .add("used", claims.chunkCount(player.getUniqueId()))
                .add("limit", claims.limitText(claims.chunkLimit(player))));
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.success", "success"));
        dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m.owner() == plugin);
    }

    public static void unclaimHere(NexusClaims plugin, Player player) {
        ChunkPos pos = ChunkPos.of(player.getLocation());
        Claim c = plugin.claims().claimAt(pos);
        ClaimResult r = plugin.claims().unclaim(player, pos);
        report(plugin, player, r, c, Placeholders.create());
        if (r.success()) {
            refunded(plugin, player, c, plugin.claims().refundFor(1));
        }
    }

    /** Tells the owner about a refund, when chunks cost money. */
    static void refunded(NexusClaims plugin, Player player, Claim c, double amount) {
        if (amount > 0 && plugin.nexus().economy().isAvailable() && c != null && !c.isServerClaim()) {
            plugin.messages().send(player, "claim.refunded", Placeholders.of("refund", plugin.nexus().economy().format(amount)));
        }
    }

    /** Asks for confirmation (in a menu), then deletes the whole claim. */
    public static void confirmDelete(NexusClaims plugin, Player player, Claim c, Menu parent) {
        if (!plugin.claims().isOwnerOrAdmin(player, c)) {
            report(plugin, player, ClaimResult.NO_PERMISSION, c, Placeholders.create());
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.delete", "Delete the claim <claim>?"))
                .placeholders(placeholders(plugin, c).add("refund",
                        plugin.nexus().economy().format(plugin.claims().refundFor(c.chunks().size()))))
                .parent(parent)
                .onConfirm(p -> {
                    Placeholders before = Placeholders.create().add("chunks", c.chunks().size());
                    double refund = plugin.claims().refundFor(c.chunks().size());
                    ClaimResult r = plugin.claims().delete(p, c);
                    report(plugin, p, r, c, before);
                    if (r.success()) {
                        refunded(plugin, p, c, refund);
                        p.closeInventory();
                        openMenu(plugin, p);
                    } else if (parent != null) {
                        parent.open(p);
                    }
                })
                .onCancel(p -> {
                    if (parent != null) {
                        parent.open(p);
                    } else {
                        p.closeInventory();
                    }
                })
                .open(player);
    }

    /** The claim where the player stands, or null after telling them they are in the wilderness. */
    static Claim here(NexusClaims plugin, Player player) {
        Claim c = plugin.claims().claimAt(player.getLocation());
        if (c == null) {
            error(plugin, player, "error.not-claimed", Placeholders.create());
        }
        return c;
    }

    static void trustCommand(NexusClaims plugin, CommandContext ctx, int offset) {
        Player p = ctx.player();
        Claim c = here(plugin, p);
        if (c == null) {
            return;
        }
        TrustLevel level = TrustLevel.BUILD;
        if (ctx.size() > offset + 1) {
            level = TrustLevel.parse(ctx.arg(offset + 1));
            if (level == null) {
                error(plugin, p, "trust.unknown-level", Placeholders.of("level", ctx.arg(offset + 1), "levels", levels()));
                return;
            }
        }
        trust(plugin, p, c, ctx.arg(offset), level, null);
    }

    /** Resolves the name (online or known to NexusCore) and trusts them. {@code after} runs on success. */
    public static void trust(NexusClaims plugin, Player actor, Claim c, String name, TrustLevel level, Runnable after) {
        withPlayer(plugin, actor, name, (uuid, realName) -> {
            ClaimResult r = plugin.claims().trust(actor, c, uuid, realName, level);
            report(plugin, actor, r, c, Placeholders.of("player", realName, "level", levelName(plugin, level)));
            if (r.success()) {
                Player target = plugin.getServer().getPlayer(uuid);
                if (target != null && !target.equals(actor)) {
                    plugin.messages().send(target, "trust.notify", placeholders(plugin, c)
                            .add("player", actor.getName()).add("level", levelName(plugin, level)));
                }
                if (after != null) {
                    after.run();
                }
            }
        });
    }

    static void untrustCommand(NexusClaims plugin, CommandContext ctx, int offset) {
        Player p = ctx.player();
        Claim c = here(plugin, p);
        if (c == null) {
            return;
        }
        Claim.Member m = plugin.claims().member(c, ctx.arg(offset));
        if (m == null) {
            report(plugin, p, ClaimResult.NOT_TRUSTED, c, Placeholders.of("player", ctx.arg(offset)));
            return;
        }
        report(plugin, p, plugin.claims().untrust(p, c, m.uuid()), c, Placeholders.of("player", m.name()));
    }

    static void flagCommand(NexusClaims plugin, CommandContext ctx) {
        Player p = ctx.player();
        Claim c = here(plugin, p);
        if (c == null) {
            return;
        }
        if (ctx.size() == 0) {
            if (!plugin.claims().canManage(p, c)) {
                report(plugin, p, ClaimResult.NO_PERMISSION, c, Placeholders.create());
                return;
            }
            new FlagsMenu(plugin, c).open(p);
            return;
        }
        ClaimFlag flag = ClaimFlag.parse(ctx.arg(0));
        if (flag == null) {
            error(plugin, p, "flags.unknown", Placeholders.of("flag", ctx.arg(0), "flags",
                    String.join(", ", Arrays.stream(ClaimFlag.values()).map(ClaimFlag::id).toList())));
            return;
        }
        boolean value;
        if (ctx.size() >= 2) {
            String v = ctx.arg(1).toLowerCase(Locale.ROOT);
            if (List.of("true", "on", "yes", "allow").contains(v)) {
                value = true;
            } else if (List.of("false", "off", "no", "deny").contains(v)) {
                value = false;
            } else {
                error(plugin, p, "flags.bad-value", Placeholders.of("value", ctx.arg(1)));
                return;
            }
        } else {
            value = !c.flag(flag);
        }
        report(plugin, p, plugin.claims().setFlag(p, c, flag, value), c, flagPlaceholders(plugin, flag, value));
    }

    public static Placeholders flagPlaceholders(NexusClaims plugin, ClaimFlag flag, boolean value) {
        return Placeholders.create()
                .add("flag", plugin.messages().file().getString("flag-names." + flag.id(), flag.id()))
                .parsed("value", plugin.messages().file().getString(value ? "format.on" : "format.off", value ? "on" : "off"));
    }

    public static String levelName(NexusClaims plugin, TrustLevel level) {
        return plugin.messages().file().getString("level-names." + level.id(), level.id());
    }

    static String levels() {
        return String.join(", ", Arrays.stream(TrustLevel.values()).map(TrustLevel::id).toList());
    }

    public static void sendInfo(NexusClaims plugin, Player player, Claim c) {
        if (c == null) {
            plugin.messages().send(player, "info.wilderness", Placeholders.of("x", player.getLocation().getBlockX() >> 4,
                    "z", player.getLocation().getBlockZ() >> 4));
            return;
        }
        Placeholders ph = placeholders(plugin, c);
        TrustLevel own = c.levelOf(player.getUniqueId());
        ph.add("your_level", c.isOwnedBy(player.getUniqueId())
                ? plugin.messages().file().getString("format.owner", "owner")
                : own == null ? plugin.messages().file().getString("format.none", "none") : levelName(plugin, own));
        List<String> members = new ArrayList<>();
        c.members().values().forEach(m -> members.add(m.name() + " (" + levelName(plugin, m.level()) + ")"));
        ph.add("members", members.isEmpty() ? plugin.messages().file().getString("format.none", "none") : String.join(", ", members));
        List<String> flags = new ArrayList<>();
        for (ClaimFlag f : ClaimFlag.values()) {
            if (c.flag(f)) {
                flags.add(plugin.messages().file().getString("flag-names." + f.id(), f.id()));
            }
        }
        ph.add("flags", flags.isEmpty() ? plugin.messages().file().getString("format.none", "none") : String.join(", ", flags));
        plugin.messages().send(player, "info.claim", ph);
    }

    static void sendList(NexusClaims plugin, CommandSender sender, UUID owner, String name) {
        List<Claim> list = plugin.claims().claimsOf(owner);
        plugin.messages().send(sender, "command.list-header", Placeholders.of("player", name, "count", list.size(),
                "chunks", plugin.claims().chunkCount(owner)));
        if (list.isEmpty()) {
            plugin.messages().send(sender, "command.list-empty", Placeholders.of("player", name));
        }
        for (Claim c : list) {
            plugin.messages().send(sender, "command.list-entry", placeholders(plugin, c));
        }
    }

    /** Standard placeholders for a claim: claim, id, owner, world, chunks, location, members. */
    /** /claim blocks: base limit, chunks earned by playtime, bonus, bought, used and left. */
    static void sendBlocks(NexusClaims plugin, CommandSender sender, UUID uuid, String name) {
        ClaimService claims = plugin.claims();
        Player online = plugin.getServer().getPlayer(uuid);
        Runnable send = () -> {
            int[] e = claims.extraChunks(uuid);
            Placeholders ph = Placeholders.create().add("player", name).add("used", claims.chunkCount(uuid))
                    .add("bonus", e[0]).add("bought", e[1]);
            if (online != null) {
                int limit = claims.chunkLimit(online);
                ph.add("base", claims.limitText(claims.baseChunkLimit(online))).add("earned", claims.earnedChunks(online))
                        .add("limit", claims.limitText(limit))
                        .add("left", limit == dev.nexus.core.permission.PermissionService.UNLIMITED ? claims.limitText(limit)
                                : String.valueOf(Math.max(0, limit - claims.chunkCount(uuid))));
                plugin.messages().send(sender, "blocks.info", ph);
            } else {
                plugin.messages().send(sender, "blocks.info-offline", ph);
            }
        };
        if (online != null) {
            send.run();
        } else {
            claims.repository().loadPlayer(uuid).thenAccept(e -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                plugin.messages().send(sender, "blocks.info-offline", Placeholders.create().add("player", name)
                        .add("used", claims.chunkCount(uuid)).add("bonus", e[0]).add("bought", e[1]));
            }));
        }
    }

    /**
     * Resolves the new owner ("server" for a server claim), asks for confirmation and transfers. {@code back} is
     * reopened on cancel.
     */
    public static void askTransfer(NexusClaims plugin, Player actor, Claim c, String targetName, Menu back) {
        boolean toServer = targetName.equalsIgnoreCase("server");
        BiConsumer<UUID, String> confirm = (uuid, name) -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("transfer.confirm", "Give <claim> to <player>?"))
                .placeholders(placeholders(plugin, c).add("player", name == null
                        ? plugin.messages().file().getString("format.server-owner", "Server") : name))
                .parent(back)
                .onConfirm(p -> {
                    ClaimResult r = plugin.claims().transfer(p, c, uuid, name);
                    report(plugin, p, r, c, Placeholders.create().add("player", name == null
                            ? plugin.messages().file().getString("format.server-owner", "Server") : name));
                    Player target = uuid == null ? null : plugin.getServer().getPlayer(uuid);
                    if (r == ClaimResult.TRANSFERRED && target != null && !target.equals(p)) {
                        plugin.messages().send(target, "transfer.received", placeholders(plugin, c).add("player", p.getName()));
                    }
                    p.closeInventory();
                })
                .open(actor);
        if (toServer) {
            confirm.accept(null, null);
        } else {
            withPlayer(plugin, actor, targetName, confirm);
        }
    }

    /** /claim import griefprevention [confirm]: dry run without confirm. */
    static void importGriefPrevention(NexusClaims plugin, CommandSender sender, boolean confirm) {
        var importer = new dev.nexus.claims.hook.GriefPreventionImporter(plugin);
        java.io.File folder = importer.dataFolder();
        if (!folder.isDirectory()) {
            plugin.messages().send(sender, "import.no-data", Placeholders.of("folder", folder.getPath()));
            return;
        }
        plugin.messages().send(sender, "import.reading", Placeholders.of("folder", folder.getPath()));
        var report = new dev.nexus.claims.hook.GriefPreventionImporter.Report();
        importer.read(folder, report).thenCombine(plugin.claims().repository().importedIds(
                        dev.nexus.claims.hook.GriefPreventionImporter.SOURCE), (list, done) -> new Object[]{list, done})
                .whenComplete((pair, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        plugin.getLogger().warning("GriefPrevention import failed: " + error);
                        plugin.messages().send(sender, "error.database");
                        return;
                    }
                    @SuppressWarnings("unchecked")
                    var list = (List<dev.nexus.claims.hook.GriefPreventionImporter.GpClaim>) pair[0];
                    @SuppressWarnings("unchecked")
                    var done = (java.util.Set<String>) pair[1];
                    importer.apply(list, done, !confirm, report);
                    Placeholders ph = Placeholders.create().add("found", report.found).add("imported", report.imported)
                            .add("chunks", report.chunks).add("already", report.alreadyImported)
                            .add("subdivisions", report.subdivisions).add("too_large", report.tooLarge)
                            .add("no_free", report.noFreeChunks).add("unreadable", report.unreadable)
                            .add("worlds", report.unknownWorlds.isEmpty() ? "-" : String.join(", ", report.unknownWorlds));
                    plugin.messages().send(sender, confirm ? "import.done" : "import.preview", ph);
                    if (confirm) {
                        plugin.nexus().audit().record(sender, plugin, "claims.import", "griefprevention",
                                report.imported + " claims, " + report.chunks + " chunks");
                    }
                }));
    }

    private static List<String> online(NexusClaims plugin) {
        return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
    }

    public static Placeholders placeholders(NexusClaims plugin, Claim c) {
        if (c == null) {
            return Placeholders.create();
        }
        return Placeholders.create()
                .add("claim", c.name())
                .add("id", c.shortId())
                .add("owner", plugin.ownerName(c))
                .add("world", c.world())
                .add("chunks", c.chunks().size())
                .add("location", c.location())
                .add("member_count", c.members().size());
    }

    /** Sends the message for a result (with the claim's placeholders, limits and cost) and plays a sound. */
    public static void report(NexusClaims plugin, Player player, ClaimResult r, Claim c, Placeholders extra) {
        ClaimService claims = plugin.claims();
        Placeholders ph = placeholders(plugin, c)
                .add("used", claims.chunkCount(player.getUniqueId()))
                .add("limit", claims.limitText(claims.chunkLimit(player)))
                .add("claim_limit", claims.limitText(claims.claimLimit(player)))
                .add("cost", plugin.nexus().economy().format(claims.settings().costPerChunk()))
                .add("buffer", claims.settings().bufferChunks())
                .add("by", r == ClaimResult.PROTECTED_AREA && claims.lastOverlap() != null ? claims.lastOverlap() : "");
        if (!ph.has("claim")) {
            ph.add("claim", "");
        }
        ph.addAll(extra);
        plugin.messages().send(player, r.messageKey(), ph);
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString(r.success() ? "sounds.success" : "sounds.error",
                r.success() ? "success" : "error"));
        if (r.success()) {
            dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m.owner() == plugin);
        }
    }

    static void error(NexusClaims plugin, Player player, String key, Placeholders ph) {
        plugin.messages().send(player, key, ph);
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.error", "error"));
    }

    /** Resolves a player name (online or known to NexusCore) and runs the action on the main thread. */
    public static void withPlayer(NexusClaims plugin, CommandSender sender, String name, BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            return;
        }
        plugin.nexus().players().lookup(name).thenAccept(found -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (found.isEmpty()) {
                plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
                return;
            }
            action.accept(found.get().uuid(), found.get().name());
        }));
    }

    private static boolean requirePlayer(NexusClaims plugin, CommandContext ctx) {
        if (ctx.isPlayer()) {
            return true;
        }
        plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
        return false;
    }

    private static BiFunction<CommandSender, String[], List<String>> trustCompleter(NexusClaims plugin) {
        return (sender, args) -> {
            if (args.length == 1) {
                List<String> out = new ArrayList<>();
                plugin.getServer().getOnlinePlayers().forEach(p -> {
                    if (!p.equals(sender)) {
                        out.add(p.getName());
                    }
                });
                return out;
            }
            return args.length == 2 ? Arrays.stream(TrustLevel.values()).map(TrustLevel::id).toList() : List.of();
        };
    }

    private static BiFunction<CommandSender, String[], List<String>> memberCompleter(NexusClaims plugin) {
        return (sender, args) -> {
            if (args.length != 1 || !(sender instanceof Player p)) {
                return List.of();
            }
            Claim c = plugin.claims().claimAt(p.getLocation());
            return c == null ? List.of() : c.members().values().stream().map(Claim.Member::name).toList();
        };
    }

    private static BiFunction<CommandSender, String[], List<String>> ownClaimNames(NexusClaims plugin) {
        return (sender, args) -> args.length == 1 && sender instanceof Player p
                ? plugin.claims().claimsOf(p.getUniqueId()).stream().map(Claim::name).toList() : List.of();
    }

    private static BiFunction<CommandSender, String[], List<String>> onlinePlayersIf(NexusClaims plugin, String node) {
        return (sender, args) -> {
            List<String> out = new ArrayList<>();
            if (args.length == 1 && plugin.nexus().permissions().has(sender, node)) {
                plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
            }
            return out;
        };
    }
}
