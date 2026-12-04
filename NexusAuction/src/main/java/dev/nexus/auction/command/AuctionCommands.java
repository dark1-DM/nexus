package dev.nexus.auction.command;

import dev.nexus.auction.AuctionCategories;
import dev.nexus.auction.AuctionResult;
import dev.nexus.auction.AuctionService;
import dev.nexus.auction.AuctionSort;
import dev.nexus.auction.Listing;
import dev.nexus.auction.NexusAuction;
import dev.nexus.auction.menu.AuctionMenu;
import dev.nexus.auction.menu.CollectionMenu;
import dev.nexus.auction.menu.HistoryMenu;
import dev.nexus.auction.menu.MyListingsMenu;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.player.PlayerRecord;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Registers /ah (auction house). Name and aliases are set in config.yml under commands.auction. */
public final class AuctionCommands {

    private static final String MANAGE = "nexusauction.admin.manage";

    private AuctionCommands() {
    }

    public static void registerAll(NexusAuction plugin) {
        plugin.nexus().commands().register(auction(plugin));
    }

    static NexusCommand auction(NexusAuction plugin) {
        AuctionService auctions = plugin.auctions();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "auction", "ah",
                List.of("auction", "auctionhouse", "nah"), "nexusauction.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new AuctionMenu(plugin, ctx.player(), null).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("sell").aliases("list", "add").permission("nexusauction.sell").playerOnly().minArgs(1)
                .executes(ctx -> {
                    double price = AuctionService.parsePrice(ctx.arg(0));
                    int amount = 0;
                    if (ctx.size() >= 2) {
                        var parsed = ctx.intArg(1, 1, 64 * 64);
                        if (parsed.isEmpty()) {
                            return; // intArg already told the player
                        }
                        amount = parsed.getAsInt();
                    }
                    Player player = ctx.player();
                    auctions.create(player, price, amount).thenAccept(result -> {
                        auctions.report(player, result.result(), result.listing());
                        if (result.result() == AuctionResult.LISTED && result.fee() > 0) {
                            msg.send(player, "auction.fee-paid", Placeholders.of("fee",
                                    plugin.nexus().economy().format(result.fee())));
                        }
                    });
                }).completes((sender, args) -> args.length == 1 ? List.of("100", "1k", "10k")
                        : args.length == 2 && sender instanceof Player p
                        ? List.of(String.valueOf(Math.max(1, p.getInventory().getItemInMainHand().getAmount()))) : List.of()));
        cmd.addSub(SubCommand.of("auction").aliases("start").permission("nexusauction.bid.create").playerOnly().minArgs(1)
                .executes(ctx -> {
                    double price = AuctionService.parsePrice(ctx.arg(0));
                    int amount = 0;
                    if (ctx.size() >= 2) {
                        var parsed = ctx.intArg(1, 1, 64 * 64);
                        if (parsed.isEmpty()) {
                            return;
                        }
                        amount = parsed.getAsInt();
                    }
                    Player player = ctx.player();
                    auctions.create(player, price, amount, true).thenAccept(result -> {
                        if (result.result() == AuctionResult.LISTED) {
                            msg.send(player, "auction.started", auctions.placeholders(result.listing()));
                            if (result.fee() > 0) {
                                msg.send(player, "auction.fee-paid", Placeholders.of("fee",
                                        plugin.nexus().economy().format(result.fee())));
                            }
                        } else {
                            auctions.report(player, result.result(), result.listing());
                        }
                    });
                }).completes((sender, args) -> args.length == 1 ? List.of("100", "1k", "10k") : List.of()));
        cmd.addSub(SubCommand.of("bid").permission("nexusauction.bid").playerOnly().minArgs(2).executes(ctx -> {
            Player player = ctx.player();
            var listing = auctions.get(ctx.arg(0)).filter(Listing::isActive);
            if (listing.isEmpty()) {
                auctions.report(player, AuctionResult.NOT_FOUND, null);
                return;
            }
            Listing l = listing.get();
            double amount = ctx.arg(1).equalsIgnoreCase("min") ? auctions.minimumBid(l)
                    : AuctionService.parsePrice(ctx.arg(1));
            auctions.placeBid(player, l.id(), amount).thenAccept(r ->
                    auctions.report(player, r, auctions.get(l.id()).orElse(l)));
        }).completes((sender, args) -> args.length == 1
                ? auctions.active(AuctionSort.ENDING, null).stream().filter(auctions::isAuction)
                        .map(Listing::shortId).limit(50).toList()
                : args.length == 2 ? List.of("min") : List.of()));
        cmd.addSub(SubCommand.of("search").aliases("find").playerOnly().minArgs(1)
                .executes(ctx -> new AuctionMenu(plugin, ctx.player(), ctx.joined(0)).open(ctx.player())));
        cmd.addSub(SubCommand.of("category").aliases("cat").playerOnly().minArgs(1).executes(ctx -> {
            Optional<AuctionCategories.Category> category = auctions.categories().get(ctx.arg(0));
            if (category.isEmpty()) {
                msg.send(ctx.sender(), "error.unknown-category", Placeholders.of("category", ctx.arg(0)));
                return;
            }
            new AuctionMenu(plugin, ctx.player(), null).category(category.get()).open(ctx.player());
        }).completes((sender, args) -> args.length == 1
                ? auctions.categories().all().stream().map(AuctionCategories.Category::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("listings").aliases("mine", "my").playerOnly().executes(ctx -> {
            if (ctx.size() >= 1 && !ctx.arg(0).equalsIgnoreCase(ctx.player().getName())) {
                if (!plugin.nexus().permissions().has(ctx.sender(), MANAGE)) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                String name = ctx.arg(0);
                Listing any = auctions.active(AuctionSort.NEWEST, null).stream()
                        .filter(l -> l.sellerName().equalsIgnoreCase(name)).findFirst().orElse(null);
                if (any == null) {
                    msg.send(ctx.sender(), "error.no-listings", Placeholders.of("player", name));
                    return;
                }
                new MyListingsMenu(plugin, any.seller(), any.sellerName()).open(ctx.player());
                return;
            }
            new MyListingsMenu(plugin, ctx.player().getUniqueId(), ctx.player().getName()).open(ctx.player());
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, MANAGE)
                ? sellers(auctions) : List.of()));
        cmd.addSub(SubCommand.of("collect").aliases("claim", "box").playerOnly()
                .executes(ctx -> new CollectionMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("history").aliases("transactions", "log").playerOnly().executes(ctx -> {
            Player viewer = ctx.player();
            if (ctx.size() == 0 || ctx.arg(0).equalsIgnoreCase(viewer.getName())) {
                new HistoryMenu(plugin, viewer, viewer.getUniqueId(), viewer.getName()).open(viewer);
                return;
            }
            if (!plugin.nexus().permissions().has(viewer, MANAGE)) {
                plugin.nexus().coreMessages().send(viewer, "general.no-permission");
                return;
            }
            findPlayer(plugin, viewer, ctx.arg(0), record ->
                    new HistoryMenu(plugin, viewer, record.uuid(), record.name()).open(viewer));
        }).completes((sender, args) -> args.length == 1 && plugin.nexus().permissions().has(sender, MANAGE)
                ? sellers(auctions) : List.of()));
        cmd.addSub(SubCommand.of("sales").aliases("recent", "pricecheck").playerOnly()
                .executes(ctx -> HistoryMenu.sales(plugin, ctx.player(), ctx.size() == 0 ? null : ctx.joined(0))
                        .open(ctx.player())));
        cmd.addSub(SubCommand.of("cancel").aliases("remove").minArgs(1).executes(ctx -> {
            var listing = auctions.get(ctx.arg(0));
            CommandSender sender = ctx.sender();
            if (listing.isEmpty()) {
                auctions.report(sender, AuctionResult.NOT_FOUND, null);
                return;
            }
            String reason = ctx.size() >= 2 ? ctx.joined(1) : null;
            auctions.cancel(sender, listing.get().id(), reason)
                    .thenAccept(r -> auctions.report(sender, r, listing.get()));
        }).completes((sender, args) -> {
            if (args.length != 1) {
                return List.of();
            }
            boolean admin = plugin.nexus().permissions().has(sender, MANAGE);
            return auctions.active(AuctionSort.NEWEST, null).stream()
                    .filter(l -> admin || sender instanceof Player p && l.seller().equals(p.getUniqueId()))
                    .map(Listing::shortId).toList();
        }));
        cmd.addSub(SubCommand.of("admin").aliases("moderate", "mod").permission(MANAGE).playerOnly()
                .executes(ctx -> new AuctionMenu(plugin, ctx.player(), ctx.size() == 0 ? null : ctx.joined(0), true)
                        .open(ctx.player())));
        cmd.addSub(SubCommand.of("purge").permission(MANAGE).minArgs(1).executes(ctx -> {
            CommandSender sender = ctx.sender();
            String name = ctx.arg(0);
            String reason = ctx.size() >= 2 ? ctx.joined(1) : null;
            Listing any = auctions.active(AuctionSort.NEWEST, null).stream()
                    .filter(l -> l.sellerName().equalsIgnoreCase(name)).findFirst().orElse(null);
            if (any == null) {
                msg.send(sender, "error.no-listings", Placeholders.of("player", name));
                return;
            }
            auctions.removeAll(sender, any.seller(), reason).thenAccept(n -> msg.send(sender, "command.purged",
                    Placeholders.of("count", n, "player", any.sellerName())));
        }).completes((sender, args) -> args.length == 1 ? sellers(auctions) : List.of()));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            var listing = auctions.get(ctx.arg(0)).filter(Listing::isActive);
            if (listing.isEmpty()) {
                auctions.report(ctx.sender(), AuctionResult.NOT_FOUND, null);
                return;
            }
            msg.send(ctx.sender(), "command.info", auctions.placeholders(listing.get()));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusauction.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        return cmd;
    }

    private static List<String> sellers(AuctionService auctions) {
        List<String> out = new ArrayList<>();
        auctions.active(AuctionSort.NEWEST, null).forEach(l -> {
            if (!out.contains(l.sellerName())) {
                out.add(l.sellerName());
            }
        });
        return out;
    }

    /** Looks a player up by name (online or stored) and runs {@code then} on the main thread. */
    private static void findPlayer(NexusAuction plugin, CommandSender sender, String name, Consumer<PlayerRecord> then) {
        plugin.nexus().players().lookup(name).whenComplete((record, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null || record == null || record.isEmpty()) {
                        plugin.nexus().coreMessages().send(sender, "general.player-not-found",
                                Placeholders.of("player", name));
                        return;
                    }
                    then.accept(record.get());
                }));
    }
}
