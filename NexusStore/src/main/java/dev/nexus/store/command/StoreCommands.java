package dev.nexus.store.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.economy.Currency;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.store.NexusStore;
import dev.nexus.store.PurchaseStore;
import dev.nexus.store.StoreCategory;
import dev.nexus.store.StoreEditor;
import dev.nexus.store.menu.CategoryMenu;
import dev.nexus.store.menu.HistoryMenu;
import dev.nexus.store.menu.StoreMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Registers /store (the GUI and the owner's editing commands) and /coins. Names and aliases are set in config.yml. */
public final class StoreCommands {

    private StoreCommands() {
    }

    public static void registerAll(NexusStore plugin) {
        plugin.nexus().commands().register(store(plugin));
        plugin.nexus().commands().register(coins(plugin));
    }

    private static NexusCommand store(NexusStore plugin) {
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "store", "store",
                List.of("coinstore", "cstore"), "nexusstore.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new StoreMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("open").aliases("category").playerOnly().minArgs(1).executes(ctx -> {
            Optional<StoreCategory> category = plugin.store().catalog().category(ctx.arg(0));
            if (category.isEmpty() || !plugin.store().canSee(ctx.player(), category.get())) {
                msg.send(ctx.sender(), "error.unknown-category", Placeholders.of("category", ctx.arg(0)));
                return;
            }
            new CategoryMenu(plugin, ctx.player(), category.get().id(), false)
                    .parent(new StoreMenu(plugin, ctx.player())).open(ctx.player());
        }).completes((sender, args) -> args.length == 1 ? categoryIds(plugin) : List.of()));
        cmd.addSub(SubCommand.of("history").permission("nexusstore.history").playerOnly()
                .executes(ctx -> HistoryMenu.open(plugin, ctx.player(), null)));
        cmd.addSub(SubCommand.of("list").permission(StoreEditor.PERMISSION).executes(ctx -> {
            for (StoreCategory c : plugin.store().catalog().categories()) {
                msg.send(ctx.sender(), "command.list-category", Placeholders.create().parsed("category", c.name())
                        .add("id", c.id()).add("products", c.products().size()));
            }
        }));
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission(StoreEditor.PERMISSION).playerOnly()
                .executes(ctx -> new StoreMenu(plugin, ctx.player(), true).open(ctx.player())));
        cmd.addSub(SubCommand.of("addcategory").permission(StoreEditor.PERMISSION).minArgs(1).executes(ctx -> {
            Material icon = ctx.size() >= 2 ? ItemParser.parseMaterial(ctx.arg(1)) : null;
            if (plugin.editor().addCategory(ctx.arg(0), icon)) {
                msg.send(ctx.sender(), "editor.category-added", Placeholders.of("category", ctx.arg(0).toLowerCase(Locale.ROOT)));
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }));
        cmd.addSub(SubCommand.of("removecategory").permission(StoreEditor.PERMISSION).minArgs(1).executes(ctx -> {
            if (plugin.editor().removeCategory(ctx.arg(0))) {
                dev.nexus.menus.NexusMenus.closeMenusOf(plugin);
                msg.send(ctx.sender(), "editor.category-removed", Placeholders.of("category", ctx.arg(0)));
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }).completes((sender, args) -> args.length == 1 ? categoryIds(plugin) : List.of()));
        cmd.addSub(SubCommand.of("addproduct").permission(StoreEditor.PERMISSION).minArgs(3).executes(ctx -> {
            double price = StoreEditor.parsePrice(ctx.arg(2));
            ItemStack hand = ctx.isPlayer() ? ctx.player().getInventory().getItemInMainHand() : null;
            if (Double.isNaN(price) || !plugin.editor().addProduct(ctx.arg(0), ctx.arg(1), hand, true, price)) {
                msg.send(ctx.sender(), "editor.failed");
            } else {
                msg.send(ctx.sender(), "editor.product-added", Placeholders.of("product", ctx.arg(1), "category", ctx.arg(0)));
            }
        }).completes((sender, args) -> args.length == 1 ? categoryIds(plugin) : List.of()));
        cmd.addSub(SubCommand.of("removeproduct").permission(StoreEditor.PERMISSION).minArgs(2).executes(ctx -> {
            if (plugin.editor().removeProduct(ctx.arg(0), ctx.arg(1))) {
                dev.nexus.menus.NexusMenus.closeMenusOf(plugin);
                msg.send(ctx.sender(), "editor.product-removed", Placeholders.of("product", ctx.arg(1), "category", ctx.arg(0)));
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }).completes((sender, args) -> productCompletions(plugin, args)));
        cmd.addSub(SubCommand.of("setprice").permission(StoreEditor.PERMISSION).minArgs(3).executes(ctx -> {
            double price = StoreEditor.parsePrice(ctx.arg(2));
            if (!Double.isNaN(price) && plugin.editor().setPrice(ctx.arg(0), ctx.arg(1), price)) {
                msg.send(ctx.sender(), "editor.saved");
            } else {
                msg.send(ctx.sender(), "editor.failed");
            }
        }).completes((sender, args) -> productCompletions(plugin, args)));
        cmd.addSub(SubCommand.of("log").permission("nexusstore.admin.log").executes(ctx -> log(plugin, ctx)));
        cmd.addSub(SubCommand.of("reload").permission("nexusstore.admin.reload").executes(ctx -> {
            long start = System.currentTimeMillis();
            plugin.reload();
            plugin.messages().send(ctx.sender(), "command.reloaded", Placeholders.create()
                    .add("ms", System.currentTimeMillis() - start)
                    .add("categories", plugin.store().catalog().categories().size())
                    .add("products", plugin.store().catalog().productCount()));
        }));
        return cmd;
    }

    private static void log(NexusStore plugin, CommandContext ctx) {
        CommandSender sender = ctx.sender();
        MessageBundle msg = plugin.messages();
        int count = 10;
        UUID who = null;
        String name = null;
        for (String arg : ctx.args()) {
            if (arg.chars().allMatch(Character::isDigit)) {
                count = Math.max(1, Math.min(50, Integer.parseInt(arg)));
            } else {
                OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(arg);
                if (target == null) {
                    msg.send(sender, "error.unknown-player", Placeholders.of("player", arg));
                    return;
                }
                who = target.getUniqueId();
                name = target.getName();
            }
        }
        final String shown = name == null ? msg.file().getString("command.log-everyone", "everyone") : name;
        final int shownCount = count;
        plugin.store().purchases().recent(who, count).whenComplete((rows, error) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        plugin.getLogger().warning("Could not read the purchase log: " + error.getMessage());
                        msg.send(sender, "command.log-failed");
                        return;
                    }
                    if (rows.isEmpty()) {
                        msg.send(sender, "command.log-empty");
                        return;
                    }
                    msg.send(sender, "command.log-header", Placeholders.of("count", shownCount, "player", shown));
                    for (PurchaseStore.Purchase row : rows) {
                        OfflinePlayer buyer = Bukkit.getOfflinePlayer(row.player());
                        msg.send(sender, "command.log-line", Placeholders.create()
                                .add("time", plugin.nexus().time().formatDateTime(row.time()))
                                .add("player", buyer.getName() == null ? row.player().toString() : buyer.getName())
                                .parsed("product", row.name()).add("price", plugin.store().format(row.price())));
                    }
                }));
    }

    private static NexusCommand coins(NexusStore plugin) {
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "coins", "coins",
                List.of("coin"), "nexusstore.coins", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> balance(plugin, ctx));
        cmd.addSub(SubCommand.of("balance").aliases("bal").permission("nexusstore.coins").executes(ctx -> balance(plugin, ctx)));
        for (String action : List.of("give", "take", "set")) {
            cmd.addSub(SubCommand.of(action).permission("nexusstore.admin.coins").minArgs(2).executes(ctx -> change(plugin, ctx, action))
                    .completes((sender, args) -> args.length == 1 ? Bukkit.getOnlinePlayers().stream().map(p -> p.getName()).toList() : List.of()));
        }
        return cmd;
    }

    private static void balance(NexusStore plugin, CommandContext ctx) {
        MessageBundle msg = plugin.messages();
        Currency currency = plugin.store().currency().orElse(null);
        if (currency == null) {
            msg.send(ctx.sender(), "coins.no-currency", Placeholders.of("currency", plugin.store().currencyId()));
            return;
        }
        if (ctx.size() >= 1 && ctx.sender().hasPermission("nexusstore.admin.coins")) {
            OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(ctx.arg(0));
            if (target == null) {
                msg.send(ctx.sender(), "error.unknown-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            msg.send(ctx.sender(), "coins.balance-other", Placeholders.of("player", target.getName() == null ? ctx.arg(0) : target.getName(),
                    "balance", currency.format(currency.balance(target))));
            return;
        }
        if (!ctx.isPlayer()) {
            cmdHelp(plugin, ctx);
            return;
        }
        msg.send(ctx.sender(), "coins.balance", Placeholders.of("balance", currency.format(currency.balance(ctx.player()))));
    }

    private static void cmdHelp(NexusStore plugin, CommandContext ctx) {
        plugin.messages().send(ctx.sender(), "coins.console-usage");
    }

    private static void change(NexusStore plugin, CommandContext ctx, String action) {
        MessageBundle msg = plugin.messages();
        Currency currency = plugin.store().currency().orElse(null);
        if (currency == null) {
            msg.send(ctx.sender(), "coins.no-currency", Placeholders.of("currency", plugin.store().currencyId()));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(ctx.arg(0));
        if (target == null) {
            msg.send(ctx.sender(), "error.unknown-player", Placeholders.of("player", ctx.arg(0)));
            return;
        }
        var amount = ctx.doubleArg(1, 0, 1_000_000_000);
        if (amount.isEmpty()) {
            return;
        }
        double value = amount.getAsDouble();
        boolean ok;
        switch (action) {
            case "give" -> ok = currency.deposit(target, value).success();
            case "take" -> ok = currency.withdraw(target, value).success();
            default -> {
                double now = currency.balance(target);
                ok = value >= now ? currency.deposit(target, value - now).success() : currency.withdraw(target, now - value).success();
            }
        }
        String name = target.getName() == null ? ctx.arg(0) : target.getName();
        Placeholders ph = Placeholders.of("player", name, "amount", currency.format(value))
                .add("balance", currency.format(currency.balance(target)));
        if (!ok) {
            msg.send(ctx.sender(), "coins.not-enough", ph);
            return;
        }
        msg.send(ctx.sender(), "coins.changed." + action, ph);
        plugin.nexus().audit().record(ctx.sender(), plugin, "store.coins." + action, name,
                currency.format(value) + " -> " + currency.format(currency.balance(target)));
    }

    private static List<String> categoryIds(NexusStore plugin) {
        return plugin.store().catalog().categories().stream().map(StoreCategory::id).toList();
    }

    private static List<String> productCompletions(NexusStore plugin, String[] args) {
        if (args.length == 1) {
            return categoryIds(plugin);
        }
        if (args.length == 2) {
            return plugin.store().catalog().category(args[0]).map(c -> c.products().stream().map(p -> p.id()).toList())
                    .orElse(new ArrayList<>());
        }
        return List.of();
    }
}
