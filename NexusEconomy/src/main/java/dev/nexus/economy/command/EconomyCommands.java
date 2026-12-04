package dev.nexus.economy.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.Account;
import dev.nexus.economy.HistoryText;
import dev.nexus.economy.LedgerResult;
import dev.nexus.economy.ExtraCurrencies;
import dev.nexus.economy.Money;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.Transaction;
import dev.nexus.economy.importer.Importer;
import dev.nexus.economy.menu.AdminAccountMenu;
import dev.nexus.economy.menu.EconomyMenu;
import dev.nexus.economy.menu.HistoryMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/** /balance, /pay, /baltop and /eco. Names and aliases come from config.yml. */
public final class EconomyCommands {

    private static final int CHAT_PAGE = 10;

    private EconomyCommands() {
    }

    public static void registerAll(NexusEconomy plugin) {
        register(plugin, balance(plugin));
        register(plugin, pay(plugin));
        register(plugin, baltop(plugin));
        register(plugin, eco(plugin));
    }

    private static void register(NexusEconomy plugin, NexusCommand cmd) {
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    // ---- /balance ----

    static NexusCommand balance(NexusEconomy plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "balance", "balance",
                List.of("bal", "money"), "nexuseconomy.balance", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            Player p = ctx.player();
            plugin.messages().send(p, "balance.self", Placeholders.of("balance",
                    plugin.bank().format(plugin.bank().balance(p.getUniqueId()))));
        });
        cmd.fallback(ctx -> {
            if (!ctx.sender().hasPermission("nexuseconomy.balance.others")) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            resolve(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> plugin.messages().send(ctx.sender(), "balance.other",
                    Placeholders.of("player", name, "balance", plugin.bank().format(plugin.bank().balance(uuid)))));
        }, onlineNames(plugin));
        return cmd;
    }

    // ---- /pay ----

    static NexusCommand pay(NexusEconomy plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "pay", "pay",
                List.of(), "nexuseconomy.pay", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "pay.usage", Placeholders.of("label", ctx.label())));
        cmd.fallback(ctx -> {
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            if (ctx.size() < 2) {
                plugin.messages().send(ctx.sender(), "pay.usage", Placeholders.of("label", ctx.label()));
                return;
            }
            Player p = ctx.player();
            OptionalLong amount = amount(plugin, p, ctx.arg(1));
            if (amount.isEmpty()) {
                return;
            }
            resolve(plugin, p, ctx.arg(0), (uuid, name) -> plugin.payments().request(p, uuid, name, amount.getAsLong(), null));
        }, (sender, args) -> args.length == 1 ? onlineNames(plugin).apply(sender, args)
                : args.length == 2 ? List.of("10", "100", "1000") : List.of());
        return cmd;
    }

    // ---- /baltop ----

    static NexusCommand baltop(NexusEconomy plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "baltop", "baltop",
                List.of("balancetop", "moneytop"), "nexuseconomy.baltop", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> baltopChat(plugin, ctx.sender(), 1));
        cmd.fallback(ctx -> {
            int page;
            try {
                page = Integer.parseInt(ctx.arg(0));
            } catch (NumberFormatException e) {
                page = 1;
            }
            baltopChat(plugin, ctx.sender(), page);
        }, (sender, args) -> List.of());
        return cmd;
    }

    static void baltopChat(NexusEconomy plugin, CommandSender sender, int page) {
        if (!plugin.bank().nexusActive()) {
            plugin.messages().send(sender, "baltop.unavailable", Placeholders.of("provider", plugin.bank().providerName()));
            return;
        }
        List<Account> top = plugin.ledger().top();
        if (top.isEmpty()) {
            plugin.messages().send(sender, "baltop.empty");
            return;
        }
        int pages = Math.max(1, (top.size() + CHAT_PAGE - 1) / CHAT_PAGE);
        int p = Math.max(1, Math.min(pages, page));
        plugin.messages().send(sender, "baltop.header", Placeholders.of("page", p, "pages", pages));
        for (int i = (p - 1) * CHAT_PAGE; i < Math.min(top.size(), p * CHAT_PAGE); i++) {
            Account a = top.get(i);
            plugin.messages().send(sender, "baltop.entry", Placeholders.of("rank", i + 1, "player", a.name(),
                    "balance", plugin.bank().format(a.balance())));
        }
        int rank = sender instanceof Player pl ? plugin.ledger().rank(pl.getUniqueId()) : 0;
        plugin.messages().send(sender, "baltop.footer", Placeholders.of("total", plugin.bank().format(plugin.ledger().totalMoney()),
                "rank", rank == 0 ? "-" : String.valueOf(rank)));
    }

    // ---- /eco ----

    static NexusCommand eco(NexusEconomy plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "eco", "eco",
                List.of("economy", "neco"), null, plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer() && ctx.sender().hasPermission("nexuseconomy.menu")) {
                new EconomyMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").permission("nexuseconomy.menu").playerOnly()
                .executes(ctx -> new EconomyMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("history").aliases("log", "transactions").permission("nexuseconomy.history").executes(ctx -> {
            int page = 1;
            String who = null;
            for (int i = 0; i < ctx.size(); i++) {
                try {
                    page = Integer.parseInt(ctx.arg(i));
                } catch (NumberFormatException e) {
                    who = ctx.arg(i);
                }
            }
            int finalPage = Math.max(1, page);
            if (who == null) {
                if (!ctx.isPlayer()) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                    return;
                }
                Player p = ctx.player();
                if (finalPage == 1 && ctx.size() == 0) {
                    new HistoryMenu(plugin, p.getUniqueId(), p.getName()).open(p);
                } else {
                    historyChat(plugin, p, p.getUniqueId(), p.getName(), finalPage);
                }
                return;
            }
            if (!ctx.sender().hasPermission("nexuseconomy.history.others")) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                return;
            }
            resolve(plugin, ctx.sender(), who, (uuid, name) -> historyChat(plugin, ctx.sender(), uuid, name, finalPage));
        }).completes(adminNames(plugin, "nexuseconomy.history.others")));
        cmd.addSub(adminChange(plugin, "give", "nexuseconomy.admin.give"));
        cmd.addSub(adminChange(plugin, "take", "nexuseconomy.admin.take"));
        cmd.addSub(adminChange(plugin, "set", "nexuseconomy.admin.set"));
        cmd.addSub(SubCommand.of("currency").aliases("currencies", "cur").permission("nexuseconomy.currency")
                .executes(ctx -> currency(plugin, ctx.sender(), List.of(ctx.args())))
                .completes((sender, args) -> {
                    if (args.length == 1) {
                        return plugin.currencies().all().stream().map(ExtraCurrencies.Extra::id).toList();
                    }
                    if (args.length == 2) {
                        List<String> out = new java.util.ArrayList<>(onlineNames(plugin).apply(sender, new String[]{args[1]}));
                        if (sender.hasPermission("nexuseconomy.admin.currency")) {
                            out.addAll(List.of("give", "take", "set"));
                        }
                        return out;
                    }
                    return args.length == 3 && List.of("give", "take", "set").contains(args[1].toLowerCase(java.util.Locale.ROOT))
                            ? onlineNames(plugin).apply(sender, new String[]{args[2]}) : List.of();
                }));
        cmd.addSub(SubCommand.of("reset").permission("nexuseconomy.admin.set").minArgs(1).executes(ctx ->
                resolve(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> applyAdmin(plugin, ctx.sender(), "reset", uuid, name,
                        plugin.settings().startingBalance())))
                .completes(onlineNames(plugin)));
        cmd.addSub(SubCommand.of("manage").aliases("account").permission("nexuseconomy.admin.set").playerOnly().minArgs(1)
                .executes(ctx -> resolve(plugin, ctx.sender(), ctx.arg(0), (uuid, name) ->
                        new AdminAccountMenu(plugin, uuid, name).open(ctx.player())))
                .completes(onlineNames(plugin)));
        cmd.addSub(SubCommand.of("import").permission("nexuseconomy.admin.import").minArgs(1).executes(ctx -> {
            boolean overwrite = ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("overwrite");
            String source = ctx.arg(0).toLowerCase(Locale.ROOT);
            Importer.Source src = switch (source) {
                case "essentials", "essentialsx" -> Importer.Source.ESSENTIALS;
                case "vault" -> Importer.Source.VAULT;
                default -> null;
            };
            if (src == null) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("import").orElseThrow());
                return;
            }
            plugin.importer().start(ctx.sender(), src, overwrite);
        }).completes((sender, args) -> args.length == 1 ? List.of("essentials", "vault")
                : args.length == 2 ? List.of("overwrite") : List.of()));
        cmd.addSub(SubCommand.of("status").aliases("info").permission("nexuseconomy.admin.reload").executes(ctx ->
                plugin.messages().send(ctx.sender(), "admin.status", Placeholders.of(
                        "provider", plugin.bank().providerName(),
                        "mode", plugin.settings().mode().name().toLowerCase(Locale.ROOT),
                        "state", plugin.isNexusActive() ? "NexusEconomy balances in use" : "using the other economy")
                        .add("accounts", plugin.ledger().accountCount())
                        .add("total", plugin.bank().format(plugin.ledger().totalMoney())))));
        cmd.addSub(SubCommand.of("reload").permission("nexuseconomy.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded");
        }));
        return cmd;
    }

    private static SubCommand adminChange(NexusEconomy plugin, String action, String permission) {
        return SubCommand.of(action).permission(permission).minArgs(2).executes(ctx -> {
            OptionalLong amount = action.equals("set") ? amountOrZero(plugin, ctx.sender(), ctx.arg(1))
                    : amount(plugin, ctx.sender(), ctx.arg(1));
            if (amount.isEmpty()) {
                return;
            }
            resolve(plugin, ctx.sender(), ctx.arg(0), (uuid, name) ->
                    applyAdmin(plugin, ctx.sender(), action, uuid, name, amount.getAsLong()));
        }).completes((sender, args) -> args.length == 1 ? onlineNames(plugin).apply(sender, args)
                : args.length == 2 ? List.of("100", "1000") : List.of());
    }

    /** give / take / set / reset, with message, target notification and admin log. */
    public static void applyAdmin(NexusEconomy plugin, CommandSender sender, String action, UUID uuid, String name, long amount) {
        String actor = sender instanceof Player p ? p.getName() : "console";
        LedgerResult r = switch (action) {
            case "give" -> plugin.bank().give(uuid, name, amount, actor);
            case "take" -> plugin.bank().take(uuid, name, amount, actor);
            default -> plugin.bank().set(uuid, name, amount, actor);
        };
        Placeholders ph = Placeholders.of("player", name, "amount", plugin.bank().format(amount),
                "balance", plugin.bank().format(r.balance()));
        if (!r.success()) {
            plugin.messages().send(sender, "admin.failed", ph.add("reason", plugin.reason(r.reason())));
            return;
        }
        String key = switch (action) {
            case "give" -> "admin.given";
            case "take" -> "admin.taken";
            case "reset" -> "admin.reset";
            default -> "admin.set";
        };
        plugin.messages().send(sender, key, ph);
        plugin.nexus().audit().record(sender, plugin, "economy." + action, name, plugin.bank().format(amount)
                + " -> balance " + plugin.bank().format(r.balance()));
        Player target = plugin.getServer().getPlayer(uuid);
        if (target != null && target != sender) {
            plugin.messages().send(target, "admin.notify-changed", ph);
        }
    }

    /**
     * {@code /eco currency} lists the extra currencies and your balances; {@code /eco currency <id> [player]} shows
     * one balance; {@code /eco currency <id> give|take|set <player> <amount>} changes it (staff, audited).
     */
    static void currency(NexusEconomy plugin, CommandSender sender, List<String> args) {
        var all = plugin.currencies().all();
        if (args.isEmpty()) {
            if (all.isEmpty()) {
                plugin.messages().send(sender, "currency.none");
                return;
            }
            plugin.messages().send(sender, "currency.header");
            for (var c : all) {
                Placeholders ph = Placeholders.create().add("id", c.id()).parsed("currency", c.displayName());
                ph.add("balance", sender instanceof Player p ? c.formatter().format(c.units(p.getUniqueId())) : "-");
                plugin.messages().send(sender, "currency.entry", ph);
            }
            return;
        }
        var currency = plugin.currencies().get(args.get(0)).orElse(null);
        if (currency == null) {
            plugin.messages().send(sender, "currency.unknown", Placeholders.of("id", args.get(0)));
            return;
        }
        String action = args.size() >= 4 ? args.get(1).toLowerCase(java.util.Locale.ROOT) : "";
        if (List.of("give", "take", "set").contains(action)) {
            if (!sender.hasPermission("nexuseconomy.admin.currency")) {
                plugin.nexus().coreMessages().send(sender, "general.no-permission");
                return;
            }
            OptionalLong amount = Money.parse(args.get(3), currency.formatter().decimals(),
                    plugin.settings().allowSuffixes());
            if (amount.isEmpty()) {
                plugin.messages().send(sender, "amount.invalid", Placeholders.of("value", args.get(3)));
                return;
            }
            long units = amount.getAsLong();
            resolve(plugin, sender, args.get(2), (uuid, name) -> {
                long after;
                if (action.equals("set")) {
                    plugin.currencies().set(uuid, currency, units);
                    after = units;
                } else {
                    after = plugin.currencies().change(uuid, currency, action.equals("give") ? units : -units, false);
                }
                Placeholders ph = Placeholders.create().add("player", name).parsed("currency", currency.displayName())
                        .add("amount", currency.formatter().format(units))
                        .add("balance", currency.formatter().format(after < 0 ? -after - 1 : after));
                if (after < 0) {
                    plugin.messages().send(sender, "currency.not-enough", ph);
                    return;
                }
                plugin.messages().send(sender, "currency.changed", ph);
                plugin.nexus().audit().record(sender, plugin, "economy.currency." + action, name, currency.id() + " "
                        + currency.formatter().format(units) + " -> " + currency.formatter().format(after));
            });
            return;
        }
        if (args.size() >= 2) {
            if (!sender.hasPermission("nexuseconomy.currency.others")) {
                plugin.nexus().coreMessages().send(sender, "general.no-permission");
                return;
            }
            resolve(plugin, sender, args.get(1), (uuid, name) -> plugin.messages().send(sender, "currency.balance",
                    Placeholders.create().add("player", name).parsed("currency", currency.displayName())
                            .add("balance", currency.formatter().format(currency.units(uuid)))));
            return;
        }
        if (!(sender instanceof Player p)) {
            plugin.nexus().coreMessages().send(sender, "general.player-only");
            return;
        }
        plugin.messages().send(sender, "currency.balance", Placeholders.create().add("player", p.getName())
                .parsed("currency", currency.displayName())
                .add("balance", currency.formatter().format(currency.units(p.getUniqueId()))));
    }

    static void historyChat(NexusEconomy plugin, CommandSender sender, UUID uuid, String name, int page) {
        plugin.repository().history(uuid, (page - 1) * CHAT_PAGE, CHAT_PAGE).whenComplete((rows, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null || rows.isEmpty()) {
                        plugin.messages().send(sender, "history.empty");
                        return;
                    }
                    plugin.messages().send(sender, "history.header", Placeholders.of("player", name, "page", page));
                    for (Transaction t : rows) {
                        plugin.messages().send(sender, "history.entry", HistoryText.placeholders(plugin, t));
                    }
                }));
    }

    // ---- helpers ----

    /** Parses an amount and reports a bad one. */
    public static OptionalLong amount(NexusEconomy plugin, CommandSender sender, String text) {
        OptionalLong v = Money.parse(text, plugin.bank().decimals(), plugin.settings().allowSuffixes());
        if (v.isEmpty()) {
            plugin.messages().send(sender, "amount.invalid", Placeholders.of("value", text));
        }
        return v;
    }

    private static OptionalLong amountOrZero(NexusEconomy plugin, CommandSender sender, String text) {
        if (text.strip().matches("0+(\\.0+)?")) {
            return OptionalLong.of(0);
        }
        return amount(plugin, sender, text);
    }

    /**
     * Finds a player by name: online first, then NexusEconomy accounts, then everyone who ever joined (NexusCore
     * profiles, looked up off the main thread). The action runs on the main thread.
     */
    public static void resolve(NexusEconomy plugin, CommandSender sender, String name, BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        Optional<UUID> account = plugin.ledger().findByName(name);
        if (account.isPresent()) {
            String stored = plugin.ledger().account(account.get()).map(Account::name).orElse(name);
            action.accept(account.get(), stored);
            return;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            plugin.messages().send(sender, "balance.unknown-player", Placeholders.of("player", name));
            return;
        }
        plugin.nexus().players().lookup(name).whenComplete((found, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null || found == null || found.isEmpty()) {
                plugin.messages().send(sender, "balance.unknown-player", Placeholders.of("player", name));
            } else {
                action.accept(found.get().uuid(), found.get().name());
            }
        }));
    }

    private static BiFunction<CommandSender, String[], List<String>> onlineNames(NexusEconomy plugin) {
        return (sender, args) -> {
            if (args.length != 1) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
            return out;
        };
    }

    private static BiFunction<CommandSender, String[], List<String>> adminNames(NexusEconomy plugin, String permission) {
        return (sender, args) -> sender.hasPermission(permission) ? onlineNames(plugin).apply(sender, args) : List.of();
    }
}
