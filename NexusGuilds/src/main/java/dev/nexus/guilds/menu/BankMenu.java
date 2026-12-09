package dev.nexus.guilds.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildAction;
import dev.nexus.guilds.GuildRepository;
import dev.nexus.guilds.GuildResult;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** Guild bank: balance, quick deposit and withdraw buttons, custom amounts and the recent history. */
public final class BankMenu extends Menu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;
    private List<GuildRepository.LogEntry> history = List.of();
    private boolean historyLoaded;

    public BankMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("bank")));
    }

    private BankMenu(NexusGuilds plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        loadHistory(player);
    }

    private void loadHistory(Player player) {
        Optional<Guild> guild = plugin.guilds().guildOf(player.getUniqueId());
        if (guild.isEmpty() || !plugin.guilds().can(guild.get(), player.getUniqueId(), GuildAction.BANK_WITHDRAW)) {
            return;
        }
        plugin.guilds().repository().recentLog(guild.get().id(), plugin.guilds().settings().logSize()).thenAccept(entries ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    history = entries;
                    historyLoaded = true;
                    if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                        refresh();
                    }
                }));
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        Optional<Guild> found = viewer == null ? Optional.empty() : plugin.guilds().guildOf(viewer.getUniqueId());
        if (found.isEmpty()) {
            if (viewer != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> viewer.closeInventory());
            }
            return;
        }
        Guild g = found.get();
        var guilds = plugin.guilds();
        Placeholders ph = Placeholders.create().add("guild", g.name()).add("balance", guilds.formatMoney(g.bank()))
                .add("limit", guilds.settings().maxBankBalance() > 0 ? guilds.formatMoney(guilds.settings().maxBankBalance()) : "no limit");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("custom-deposit", click -> GuildMenus.prompt(plugin, click.player(), "prompt.deposit", "<gray>Type the amount to deposit:",
                text -> amount(click.player(), text, true)));
        actions.put("custom-withdraw", click -> GuildMenus.prompt(plugin, click.player(), "prompt.withdraw", "<gray>Type the amount to withdraw:",
                text -> amount(click.player(), text, false)));
        template.apply(this, ph, actions);
        List<Double> amounts = guilds.settings().quickAmounts();
        place('D', amounts, ph, true, viewer, g);
        place('W', amounts, ph, false, viewer, g);
        if (!guilds.can(g, viewer.getUniqueId(), GuildAction.BANK_DEPOSIT)) {
            template.slots('c').forEach(slot -> set(slot, (MenuItem) null));
        }
        boolean withdraw = guilds.can(g, viewer.getUniqueId(), GuildAction.BANK_WITHDRAW);
        if (!withdraw) {
            template.slots('w').forEach(slot -> set(slot, (MenuItem) null));
            template.slots('H').forEach(slot -> set(slot, (MenuItem) null));
        } else {
            for (int slot : template.slots('H')) {
                ItemBuilder b = ItemBuilder.from(template.item("history-item", ph));
                SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
                if (historyLoaded && history.isEmpty()) {
                    b.addLore(List.of(plugin.messages().text("menus.bank.history-empty", "<dark_gray>Nothing yet", viewer)), Placeholders.create());
                }
                for (GuildRepository.LogEntry e : history) {
                    b.addLore(List.of("<dark_gray><time> <gray><player> <white><text>"), Placeholders.create()
                            .add("time", fmt.format(new java.util.Date(e.at()))).add("player", e.actor()).add("text", e.text()));
                }
                set(slot, MenuItem.display(b.build()));
            }
        }
    }

    private void place(char symbol, List<Double> amounts, Placeholders base, boolean deposit, Player viewer, Guild g) {
        var guilds = plugin.guilds();
        GuildAction action = deposit ? GuildAction.BANK_DEPOSIT : GuildAction.BANK_WITHDRAW;
        List<Integer> slots = template.slots(symbol);
        for (int i = 0; i < slots.size(); i++) {
            if (i >= amounts.size() || !guilds.can(g, viewer.getUniqueId(), action)) {
                set(slots.get(i), (MenuItem) null);
                continue;
            }
            double amount = amounts.get(i);
            Placeholders ph = Placeholders.create().addAll(base).add("amount", guilds.formatMoney(amount));
            ItemStack stack = template.item(deposit ? "deposit-item" : "withdraw-item", ph);
            set(slots.get(i), MenuItem.of(stack, click -> {
                var future = deposit ? guilds.deposit(click.player(), amount) : guilds.withdraw(click.player(), amount);
                GuildMenus.reportLater(plugin, click.player(), future, () -> GuildMenus.refreshAll(plugin));
            }));
        }
    }

    private void amount(Player player, String text, boolean deposit) {
        double value;
        try {
            value = Double.parseDouble(text.trim().replace(",", "."));
        } catch (NumberFormatException e) {
            GuildMenus.report(plugin, player, GuildResult.INVALID_AMOUNT);
            new BankMenu(plugin).parent(parent()).open(player);
            return;
        }
        var future = deposit ? plugin.guilds().deposit(player, value) : plugin.guilds().withdraw(player, value);
        GuildMenus.reportLater(plugin, player, future, () -> new BankMenu(plugin).parent(parent()).open(player));
    }
}
