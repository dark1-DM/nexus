package dev.nexus.bank.menu;

import dev.nexus.bank.Amounts;
import dev.nexus.bank.NexusBank;
import dev.nexus.bank.command.BankCommands;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Balance and quick deposit and withdraw buttons (the amounts come from config.yml). */
public final class BankMenu extends Menu {

    private final NexusBank plugin;
    private final MenuTemplate template;
    private volatile long bank;

    public BankMenu(NexusBank plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("bank")));
    }

    private BankMenu(NexusBank plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().balance(player.getUniqueId()).thenAccept(v -> {
            bank = v;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory() != null && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer == null) {
            return;
        }
        List<Long> amounts = plugin.service().settings().menuAmountsCents();
        long wallet = BankCommands.wallet(plugin, viewer);
        Placeholders ph = Placeholders.create().add("bank", Amounts.format(bank)).add("wallet", Amounts.format(wallet))
                .add("interest", Amounts.format(plugin.service().projectedInterest(bank)))
                .add("rate", String.format(java.util.Locale.ROOT, "%.3f", plugin.service().settings().dailyRate() * 100))
                .add("a1", Amounts.format(amounts.get(0))).add("a2", Amounts.format(amounts.get(Math.min(1, amounts.size() - 1))))
                .add("a3", Amounts.format(amounts.get(Math.min(2, amounts.size() - 1))));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        for (int i = 0; i < 3; i++) {
            long cents = amounts.get(Math.min(i, amounts.size() - 1));
            actions.put("dep" + (i + 1), click -> plugin.service().deposit(click.player(), cents).thenAccept(r -> done(click.player(), r, cents, "deposited")));
            actions.put("wd" + (i + 1), click -> plugin.service().withdraw(click.player(), cents).thenAccept(r -> done(click.player(), r, cents, "withdrawn")));
        }
        actions.put("depall", click -> {
            long all = BankCommands.wallet(plugin, click.player());
            plugin.service().deposit(click.player(), all).thenAccept(r -> done(click.player(), r, all, "deposited"));
        });
        actions.put("wdall", click -> plugin.service().balance(click.player().getUniqueId()).thenCompose(v ->
                plugin.service().withdraw(click.player(), v).thenAccept(r -> done(click.player(), r, v, "withdrawn"))));
        actions.put("dep-custom", click -> askAmount(click.player(), "deposit"));
        actions.put("wd-custom", click -> askAmount(click.player(), "withdraw"));
        actions.put("send", click -> new PlayersMenu(plugin).parent(this).open(click.player()));
        actions.put("history", click -> new HistoryMenu(plugin).parent(this).open(click.player()));
        template.apply(this, ph, actions);
    }

    /** Closes the menu, asks for an amount in chat and runs the deposit or withdrawal; {@code all} works too. */
    private void askAmount(Player player, String kind) {
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("prompt.amount-" + kind,
                "<gray>Type the amount (or cancel):", player)).thenAccept(text -> {
            if (text.isEmpty() || !player.isOnline()) {
                return;
            }
            boolean all = text.get().trim().equalsIgnoreCase("all");
            java.util.OptionalLong typed = all ? java.util.OptionalLong.empty() : Amounts.parse(text.get());
            if (!all && typed.isEmpty()) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    plugin.messages().send(player, "error.amount");
                    open(player);
                });
                return;
            }
            if (kind.equals("deposit")) {
                long cents = all ? BankCommands.wallet(plugin, player) : typed.getAsLong();
                plugin.service().deposit(player, cents).thenAccept(r -> done(player, r, cents, "deposited"));
            } else if (all) {
                plugin.service().balance(player.getUniqueId()).thenCompose(v -> plugin.service().withdraw(player, v)
                        .thenAccept(r -> done(player, r, v, "withdrawn")));
            } else {
                plugin.service().withdraw(player, typed.getAsLong()).thenAccept(r -> done(player, r, typed.getAsLong(), "withdrawn"));
            }
        });
    }

    private void done(Player p, dev.nexus.bank.BankService.Result r, long cents, String verb) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            BankCommands.report(plugin, p, r, cents, verb);
            if (!p.isOnline()) {
                return;
            }
            if (p.getOpenInventory().getTopInventory().getHolder(false) == this) {
                onOpen(p);
            } else {
                open(p);
            }
        });
    }
}
