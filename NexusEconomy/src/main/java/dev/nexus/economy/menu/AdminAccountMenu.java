package dev.nexus.economy.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.command.EconomyCommands;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;

/** Staff view of one account: give, take, set, reset and history. */
public final class AdminAccountMenu extends Menu {

    private final NexusEconomy plugin;
    private final MenuTemplate template;
    private final UUID target;
    private final String name;

    public AdminAccountMenu(NexusEconomy plugin, UUID target, String name) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("account")), target, name);
    }

    private AdminAccountMenu(NexusEconomy plugin, MenuTemplate template, UUID target, String name) {
        super(plugin, template.title(Placeholders.of("target", name)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.target = target;
        this.name = name;
        template.configure(this);
        permission("nexuseconomy.admin.set");
    }

    @Override
    protected void render() {
        Placeholders ph = Placeholders.of("target", name,
                "target_balance", plugin.bank().format(plugin.bank().balance(target)),
                "starting", plugin.bank().format(plugin.settings().startingBalance()));
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "give", c -> prompt(c.player(), "give", "admin.prompt-give"),
                "take", c -> prompt(c.player(), "take", "admin.prompt-take"),
                "set", c -> prompt(c.player(), "set", "admin.prompt-set"),
                "reset", c -> confirm(c.player(), "reset", plugin.settings().startingBalance(), "admin.confirm-reset"),
                "history", c -> new HistoryMenu(plugin, target, name).parent(this).open(c.player()));
        template.apply(this, ph, actions);
        int infoSlot = template.slots('i').isEmpty() ? -1 : template.slots('i').getFirst();
        if (infoSlot >= 0 && items().get(infoSlot) != null) {
            set(infoSlot, ItemBuilder.from(items().get(infoSlot).item())
                    .skullOwner(plugin.getServer().getOfflinePlayer(target)).build());
        }
    }

    private void prompt(Player staff, String action, String promptKey) {
        staff.closeInventory();
        plugin.nexus().chatInput().request(staff, plugin.promptText(promptKey, name)).thenAccept(text -> {
            if (text.isEmpty() || !staff.isOnline()) {
                return;
            }
            OptionalLong amount = action.equals("set") && text.get().strip().matches("0+(\\.0+)?")
                    ? OptionalLong.of(0) : EconomyCommands.amount(plugin, staff, text.get());
            if (amount.isEmpty()) {
                return;
            }
            if (action.equals("set")) {
                confirm(staff, "set", amount.getAsLong(), "admin.confirm-set");
            } else {
                EconomyCommands.applyAdmin(plugin, staff, action, target, name, amount.getAsLong());
                open(staff);
            }
        });
    }

    private void confirm(Player staff, String action, long amount, String questionKey) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString(questionKey, "Are you sure?"))
                .placeholders(Placeholders.of("player", name, "amount", plugin.bank().format(amount)))
                .parent(this)
                .onConfirm(p -> {
                    EconomyCommands.applyAdmin(plugin, p, action, target, name, amount);
                    open(p);
                })
                .open(staff);
    }
}
