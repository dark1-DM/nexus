package dev.nexus.economy.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Consumer;

/** /eco: balance, pay, history, richest players and (staff) account management. */
public final class EconomyMenu extends Menu {

    private final NexusEconomy plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public EconomyMenu(NexusEconomy plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("main")), viewer);
    }

    private EconomyMenu(NexusEconomy plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected void render() {
        int rank = plugin.ledger().rank(viewer.getUniqueId());
        Placeholders ph = Placeholders.of("player", viewer.getName(),
                "balance", plugin.bank().format(plugin.bank().balance(viewer.getUniqueId())),
                "rank", rank == 0 ? "-" : String.valueOf(rank))
                .add("total", plugin.bank().nexusActive() ? plugin.bank().format(plugin.ledger().totalMoney()) : "-")
                .add("provider", plugin.bank().providerName())
                .add("symbol", plugin.settings().format().symbol());
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "pay", c -> new PlayersMenu(plugin, c.player(), PlayersMenu.Mode.PAY).parent(this).open(c.player()),
                "history", c -> new HistoryMenu(plugin, c.player().getUniqueId(), c.player().getName()).parent(this).open(c.player()),
                "top", c -> new TopMenu(plugin, c.player()).parent(this).open(c.player()),
                "admin", c -> new PlayersMenu(plugin, c.player(), PlayersMenu.Mode.MANAGE).parent(this).open(c.player()));
        template.apply(this, ph, actions);
    }
}
