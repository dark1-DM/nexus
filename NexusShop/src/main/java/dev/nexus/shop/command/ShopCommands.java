package dev.nexus.shop.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.shop.NexusShop;
import dev.nexus.shop.ShopCategory;
import dev.nexus.shop.ShopItem;
import dev.nexus.shop.ShopService;
import dev.nexus.shop.Transaction;
import dev.nexus.shop.menu.CategoryMenu;
import dev.nexus.shop.menu.ShopMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/** Registers /shop (opens the GUI), /sell and /worth. Names and aliases are set in config.yml. */
public final class ShopCommands {

    private ShopCommands() {
    }

    public static void registerAll(NexusShop plugin) {
        plugin.nexus().commands().register(shop(plugin));
        plugin.nexus().commands().register(sell(plugin));
        plugin.nexus().commands().register(worth(plugin));
    }

    static NexusCommand shop(NexusShop plugin) {
        MessageBundle msg = plugin.messages();
        ShopService shop = plugin.shop();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "shop", "shop",
                List.of("nshop", "market"), "nexusshop.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new ShopMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("open").aliases("category").playerOnly().minArgs(1)
                .executes(ctx -> openCategory(plugin, ctx.player(), ctx.arg(0)))
                .completes(categories(plugin)));
        cmd.addSub(SubCommand.of("search").aliases("find").playerOnly().minArgs(1)
                .executes(ctx -> CategoryMenu.searchAll(plugin, ctx.player(), String.join(" ", ctx.args()))
                        .open(ctx.player())));
        cmd.addSub(SubCommand.of("sellall").permission("nexusshop.sell").playerOnly()
                .executes(ctx -> shop.reportSellAll(ctx.player(), shop.sellAll(ctx.player()))));
        String edit = dev.nexus.shop.ShopEditor.PERMISSION;
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission(edit).playerOnly()
                .executes(ctx -> new ShopMenu(plugin, ctx.player(), true).open(ctx.player())));
        cmd.addSub(SubCommand.of("additem").permission(edit).playerOnly().minArgs(4).executes(ctx -> {
            ItemStack hand = ctx.player().getInventory().getItemInMainHand();
            double buy = dev.nexus.shop.ShopEditor.parsePrice(ctx.arg(2));
            double sell = dev.nexus.shop.ShopEditor.parsePrice(ctx.arg(3));
            if (hand.getType().isAir()) {
                msg.send(ctx.sender(), "editor.hold-item");
            } else if (Double.isNaN(buy) || Double.isNaN(sell)
                    || !plugin.editor().addItem(ctx.arg(0), ctx.arg(1), hand, hand.getAmount(), buy, sell)) {
                msg.send(ctx.sender(), "editor.failed");
            } else {
                msg.send(ctx.sender(), "editor.item-added", Placeholders.of("id", ctx.arg(1), "category", ctx.arg(0)));
            }
        }).completes((sender, args) -> args.length == 1 ? categoryIds(plugin)
                : args.length == 3 || args.length == 4 ? List.of("off", "10", "100") : List.of()));
        cmd.addSub(SubCommand.of("removeitem").permission(edit).minArgs(2).executes(ctx -> {
            if (plugin.editor().removeItem(ctx.arg(0), ctx.arg(1))) {
                msg.send(ctx.sender(), "editor.item-removed", Placeholders.of("id", ctx.arg(1), "category", ctx.arg(0)));
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }).completes(itemIds(plugin)));
        cmd.addSub(SubCommand.of("setprice").permission(edit).minArgs(4).executes(ctx -> {
            double buy = dev.nexus.shop.ShopEditor.parsePrice(ctx.arg(2));
            double sell = dev.nexus.shop.ShopEditor.parsePrice(ctx.arg(3));
            if (!Double.isNaN(buy) && !Double.isNaN(sell) && plugin.editor().setPrices(ctx.arg(0), ctx.arg(1), buy, sell)) {
                msg.send(ctx.sender(), "editor.saved");
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }).completes(itemIds(plugin)));
        cmd.addSub(SubCommand.of("addcategory").permission(edit).minArgs(1).executes(ctx -> {
            org.bukkit.Material icon = ctx.size() >= 2 ? dev.nexus.core.item.ItemParser.parseMaterial(ctx.arg(1)) : null;
            if (plugin.editor().addCategory(ctx.arg(0), icon, null)) {
                msg.send(ctx.sender(), "editor.category-added", Placeholders.of("category", ctx.arg(0)));
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }));
        cmd.addSub(SubCommand.of("removecategory").permission(edit).minArgs(1).executes(ctx -> {
            if (plugin.editor().removeCategory(ctx.arg(0))) {
                dev.nexus.menus.NexusMenus.closeMenusOf(plugin);
                msg.send(ctx.sender(), "editor.category-removed", Placeholders.of("category", ctx.arg(0)));
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }).completes((sender, args) -> args.length == 1 ? categoryIds(plugin) : List.of()));
        cmd.addSub(SubCommand.of("list").permission("nexusshop.admin.list").executes(ctx -> {
            for (ShopCategory c : shop.catalog().categories()) {
                msg.send(ctx.sender(), "command.list-category", Placeholders.create().parsed("category", c.name())
                        .add("id", c.id()).add("items", c.items().size()));
            }
        }));
        cmd.addSub(SubCommand.of("restock").permission(edit).minArgs(1).executes(ctx -> {
            List<ShopItem> items;
            if (ctx.arg(0).equalsIgnoreCase("all")) {
                items = shop.catalog().allItems();
            } else if (ctx.size() >= 2) {
                items = shop.catalog().find(ctx.arg(0), ctx.arg(1)).map(List::of).orElse(List.of());
            } else {
                items = shop.catalog().category(ctx.arg(0)).map(c -> c.items()).orElse(List.of());
            }
            int done = 0;
            for (ShopItem item : items) {
                if (shop.stock().restock(item)) {
                    done++;
                }
            }
            if (done > 0) {
                plugin.nexus().audit().record(ctx.sender(), plugin, "shop.restock", String.join(" ", ctx.args()),
                        done + " items");
            }
            msg.send(ctx.sender(), done == 0 ? "command.restock-none" : "command.restocked", Placeholders.of("count", done));
        }).completes((sender, args) -> {
            if (args.length == 1) {
                List<String> out = new java.util.ArrayList<>(categoryIds(plugin));
                out.add("all");
                return out;
            }
            return args.length == 2 ? plugin.shop().catalog().category(args[0])
                    .map(c -> c.items().stream().filter(i -> i.stock() != null).map(ShopItem::id).toList())
                    .orElse(List.of()) : List.of();
        }));
        cmd.addSub(SubCommand.of("resetprice").permission(edit).minArgs(1).executes(ctx -> {
            if (shop.prices() == null || !shop.prices().settings().enabled()) {
                msg.send(ctx.sender(), "command.dynamic-off");
                return;
            }
            List<ShopItem> items;
            if (ctx.arg(0).equalsIgnoreCase("all")) {
                items = shop.catalog().allItems();
            } else if (ctx.size() >= 2) {
                items = shop.catalog().find(ctx.arg(0), ctx.arg(1)).map(List::of).orElse(List.of());
            } else {
                items = shop.catalog().category(ctx.arg(0)).map(c -> c.items()).orElse(List.of());
            }
            items.forEach(shop.prices()::reset);
            if (!items.isEmpty()) {
                plugin.nexus().audit().record(ctx.sender(), plugin, "shop.reset-price", String.join(" ", ctx.args()),
                        items.size() + " items");
            }
            msg.send(ctx.sender(), "command.prices-reset", Placeholders.of("count", items.size()));
        }).completes((sender, args) -> {
            if (args.length == 1) {
                List<String> out = new java.util.ArrayList<>(categoryIds(plugin));
                out.add("all");
                return out;
            }
            return args.length == 2 ? plugin.shop().catalog().category(args[0])
                    .map(c -> c.items().stream().map(ShopItem::id).toList()).orElse(List.of()) : List.of();
        }));
        cmd.addSub(SubCommand.of("log").aliases("transactions").permission("nexusshop.admin.log").executes(ctx -> {
            CommandSender sender = ctx.sender();
            int count = 10;
            String name = null;
            for (String arg : ctx.args()) {
                if (arg.matches("\\d{1,3}")) {
                    count = Math.max(1, Math.min(100, Integer.parseInt(arg)));
                } else {
                    name = arg;
                }
            }
            int limit = count;
            if (name == null) {
                showLog(plugin, sender, null, null, limit);
                return;
            }
            String wanted = name;
            plugin.nexus().players().lookup(wanted).whenComplete((record, error) ->
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (error != null || record == null || record.isEmpty()) {
                            plugin.nexus().coreMessages().send(sender, "general.player-not-found",
                                    Placeholders.of("player", wanted));
                            return;
                        }
                        showLog(plugin, sender, record.get().uuid(), record.get().name(), limit);
                    }));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusshop.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.create()
                    .add("ms", (System.nanoTime() - start) / 1_000_000)
                    .add("categories", plugin.shop().catalog().categories().size())
                    .add("items", plugin.shop().catalog().allItems().size()));
        }));
        // /shop <category> opens that category directly.
        cmd.fallback(ctx -> {
            if (ctx.isPlayer()) {
                openCategory(plugin, ctx.player(), ctx.arg(0));
            } else {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
            }
        }, categories(plugin));
        return cmd;
    }

    static NexusCommand sell(NexusShop plugin) {
        ShopService shop = plugin.shop();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "sell", "sell",
                List.of("nsell"), "nexusshop.sell", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                sellHand(plugin, ctx.player());
            }
        });
        cmd.addSub(SubCommand.of("hand").playerOnly().executes(ctx -> sellHand(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("all").aliases("inventory", "inv").playerOnly()
                .executes(ctx -> shop.reportSellAll(ctx.player(), shop.sellAll(ctx.player()))));
        return cmd;
    }

    static NexusCommand worth(NexusShop plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "worth", "worth",
                List.of("price"), "nexusshop.worth", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!requirePlayer(plugin, ctx)) {
                return;
            }
            Player p = ctx.player();
            ItemStack hand = p.getInventory().getItemInMainHand();
            Optional<ShopItem> item = plugin.shop().catalog().sellableFor(hand).filter(i -> plugin.shop().canAccess(p, i));
            if (item.isEmpty()) {
                plugin.messages().send(p, "command.worth-none");
                return;
            }
            plugin.messages().send(p, "command.worth", plugin.shop().placeholders(item.get())
                    .add("amount", hand.getAmount())
                    .add("money", plugin.nexus().economy().format(Math.max(0, plugin.shop().worth(p, hand)))));
        });
        return cmd;
    }

    static void sellHand(NexusShop plugin, Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        Optional<ShopItem> item = plugin.shop().catalog().sellableFor(hand);
        if (item.isEmpty()) {
            plugin.messages().send(player, "error.nothing-to-sell");
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        int units = hand.getAmount() / item.get().unit();
        if (units == 0) {
            plugin.shop().report(player, Transaction.fail(dev.nexus.shop.ShopResult.NOT_ENOUGH_ITEMS, item.get()));
            return;
        }
        plugin.shop().report(player, plugin.shop().sell(player, item.get(), units));
    }

    static void openCategory(NexusShop plugin, Player player, String id) {
        Optional<ShopCategory> category = plugin.shop().catalog().category(id).filter(c -> plugin.shop().canAccess(player, c));
        if (category.isEmpty()) {
            plugin.messages().send(player, "error.unknown-category", Placeholders.of("category", id));
            return;
        }
        new CategoryMenu(plugin, player, category.get().id()).parent(new ShopMenu(plugin, player)).open(player);
    }

    private static boolean requirePlayer(NexusShop plugin, CommandContext ctx) {
        if (ctx.isPlayer()) {
            return true;
        }
        plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
        return false;
    }

    private static BiFunction<CommandSender, String[], List<String>> categories(NexusShop plugin) {
        return (sender, args) -> args.length == 1
                ? plugin.shop().catalog().categories().stream()
                .filter(c -> !(sender instanceof Player p) || plugin.shop().canAccess(p, c)).map(ShopCategory::id).toList()
                : List.of();
    }

    private static List<String> categoryIds(NexusShop plugin) {
        return plugin.shop().catalog().categories().stream().map(ShopCategory::id).toList();
    }

    /** Prints the latest log rows (newest first). */
    private static void showLog(NexusShop plugin, CommandSender sender, java.util.UUID player, String name, int limit) {
        MessageBundle msg = plugin.messages();
        plugin.shop().recentLog(player, limit).whenComplete((rows, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        msg.send(sender, "command.log-failed");
                        return;
                    }
                    if (rows.isEmpty()) {
                        msg.send(sender, "command.log-empty");
                        return;
                    }
                    msg.send(sender, "command.log-header", Placeholders.create().add("count", rows.size())
                            .add("player", name == null ? msg.file().getString("command.log-everyone", "everyone") : name));
                    for (var row : rows) {
                        String who = plugin.getServer().getOfflinePlayer(row.player()).getName();
                        String item = plugin.shop().catalog().find(row.category(), row.item())
                                .map(ShopItem::displayName).orElse(row.item());
                        msg.send(sender, row.action().equals("BUY") ? "command.log-buy" : "command.log-sell",
                                Placeholders.create()
                                        .add("time", plugin.nexus().time().formatDateTime(row.time()))
                                        .add("player", who == null ? row.player().toString().substring(0, 8) : who)
                                        .add("amount", row.amount())
                                        .add("item", item)
                                        .add("money", plugin.nexus().economy().format(row.money())));
                    }
                }));
    }

    private static BiFunction<CommandSender, String[], List<String>> itemIds(NexusShop plugin) {
        return (sender, args) -> {
            if (args.length == 1) {
                return categoryIds(plugin);
            }
            if (args.length == 2) {
                return plugin.shop().catalog().category(args[0])
                        .map(c -> c.items().stream().map(ShopItem::id).toList()).orElse(List.of());
            }
            return args.length <= 4 ? List.of("off", "10", "100") : List.of();
        };
    }
}
