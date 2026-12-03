package dev.nexus.economy.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.command.EconomyCommands;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/** Online players as heads: click to pay one (amount typed in chat), or, for staff, to open their account. */
public final class PlayersMenu extends PaginatedMenu {

    public enum Mode { PAY, MANAGE }

    private final NexusEconomy plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final Mode mode;

    public PlayersMenu(NexusEconomy plugin, Player viewer, Mode mode) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("players")), viewer, mode);
    }

    private PlayersMenu(NexusEconomy plugin, MenuTemplate template, Player viewer, Mode mode) {
        super(plugin, template.title(Placeholders.of("mode", modeText(template, mode))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.mode = mode;
        template.configure(this);
        if (mode == Mode.MANAGE) {
            permission("nexuseconomy.admin.set");
        } else {
            permission("nexuseconomy.pay");
        }
    }

    private static String modeText(MenuTemplate template, Mode mode) {
        return template.section().getString(mode == Mode.PAY ? "mode-pay" : "mode-manage", mode.name().toLowerCase());
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<Player> players = new ArrayList<>(plugin.getServer().getOnlinePlayers());
        players.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
        List<MenuItem> out = new ArrayList<>();
        for (Player target : players) {
            if (mode == Mode.PAY && (target.equals(viewer) || !viewer.canSee(target))) {
                continue;
            }
            Placeholders ph = Placeholders.of("target", target.getName(), "mode", modeText(template, mode),
                    "target_balance", plugin.bank().format(plugin.bank().balance(target.getUniqueId())));
            ItemStack head = ItemBuilder.from(template.item("player-item", ph)).skullOwner(target).build();
            out.add(MenuItem.of(head, click -> {
                if (mode == Mode.MANAGE) {
                    new AdminAccountMenu(plugin, target.getUniqueId(), target.getName()).parent(this).open(click.player());
                } else {
                    askAmount(click.player(), target);
                }
            }));
        }
        return out;
    }

    private void askAmount(Player payer, Player target) {
        payer.closeInventory();
        String prompt = plugin.promptText("pay.prompt", target.getName());
        plugin.nexus().chatInput().request(payer, prompt).thenAccept(text -> {
            if (text.isEmpty() || !payer.isOnline()) {
                return;
            }
            OptionalLong amount = EconomyCommands.amount(plugin, payer, text.get());
            if (amount.isPresent()) {
                plugin.payments().request(payer, target.getUniqueId(), target.getName(), amount.getAsLong(), this);
            }
        });
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("balance", plugin.bank().format(plugin.bank().balance(viewer.getUniqueId())),
                "mode", modeText(template, mode)), Map.of());
    }
}
