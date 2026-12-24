package dev.nexus.bank.menu;

import dev.nexus.bank.Amounts;
import dev.nexus.bank.BankService;
import dev.nexus.bank.NexusBank;
import dev.nexus.bank.command.BankCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/** Online players to send bank money to: pick a head, type the amount in chat. */
public final class PlayersMenu extends PaginatedMenu {

    private final NexusBank plugin;
    private final MenuTemplate template;

    public PlayersMenu(NexusBank plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("players")));
    }

    private PlayersMenu(NexusBank plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Player viewer = viewer();
        List<Player> players = new ArrayList<>(plugin.getServer().getOnlinePlayers());
        players.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
        List<MenuItem> out = new ArrayList<>();
        for (Player target : players) {
            if (viewer == null || target.equals(viewer) || !viewer.canSee(target)) {
                continue;
            }
            var head = ItemBuilder.from(template.item("player-item", Placeholders.of("target", target.getName())))
                    .skullOwner(target).build();
            out.add(MenuItem.of(head, click -> ask(click.player(), target)));
        }
        return out;
    }

    private void ask(Player sender, Player target) {
        sender.closeInventory();
        plugin.nexus().chatInput().request(sender, plugin.messages().text("prompt.send", "<gray>Amount to send (or cancel):", sender)
                .replace("<player>", target.getName())).thenAccept(text -> {
            if (text.isEmpty() || !sender.isOnline()) {
                return;
            }
            OptionalLong cents = Amounts.parse(text.get());
            if (cents.isEmpty()) {
                plugin.getServer().getScheduler().runTask(plugin, () -> plugin.messages().send(sender, "error.amount"));
                return;
            }
            plugin.service().send(sender, target, cents.getAsLong()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                BankCommands.report(plugin, sender, r, cents.getAsLong(), "sent");
                if (r == BankService.Result.OK && target.isOnline()) {
                    plugin.messages().send(target, "received", Placeholders.of("amount", Amounts.format(cents.getAsLong()),
                            "player", sender.getName()));
                }
            }));
        });
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
