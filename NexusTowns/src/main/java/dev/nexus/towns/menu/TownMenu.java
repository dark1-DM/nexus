package dev.nexus.towns.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.towns.Amounts;
import dev.nexus.towns.NexusTowns;
import dev.nexus.towns.Town;
import dev.nexus.towns.TownService;
import dev.nexus.towns.command.TownCommands;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** The hub of a resident: town facts and the buttons for residents, treasury, plots, claiming, leaving. Buttons show only what the role may do. */
public final class TownMenu extends Menu {

    private final NexusTowns plugin;
    private final MenuTemplate template;

    public TownMenu(NexusTowns plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("town")));
    }

    private TownMenu(NexusTowns plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.titleWith(p -> {
            Town t = plugin.service().town(p.getUniqueId());
            return Placeholders.of("town", t == null ? "-" : t.name());
        });
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        TownService svc = plugin.service();
        Town t = viewer == null ? null : svc.town(viewer.getUniqueId());
        if (t == null) {
            template.apply(this, Placeholders.of("town", "-"), Map.of());
            return;
        }
        Town.Role role = t.roleOf(viewer.getUniqueId());
        boolean staff = role.atLeast(Town.Role.ASSISTANT);
        boolean mayor = role == Town.Role.MAYOR;
        Placeholders ph = Placeholders.create().add("town", t.name()).add("mayor", t.residents().get(t.mayor()).name())
                .add("residents", String.valueOf(t.residents().size())).add("chunks", String.valueOf(svc.chunkCount(t))).add("limit", String.valueOf(svc.chunkLimit(t)))
                .add("treasury", Amounts.format(t.treasuryCents())).add("tax", Amounts.format(t.taxCents())).add("role", role.name().toLowerCase())
                .add("claimcost", Amounts.format(svc.chunkCostCents())).add("state", t.open() ? "open to everyone" : "invite only");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("residents", c -> new ResidentsMenu(plugin).parent(this).open(c.player()));
        actions.put("treasury", c -> new TreasuryMenu(plugin).parent(this).open(c.player()));
        actions.put("plots", c -> new PlotMenu(plugin).parent(this).open(c.player()));
        actions.put("towns", c -> new TownsMenu(plugin).parent(this).open(c.player()));
        if (staff) {
            actions.put("claim", c -> {
                TownCommands.report(plugin, c.player(), svc.claimChunk(c.player()));
                refresh();
            });
            actions.put("unclaim", c -> {
                TownCommands.report(plugin, c.player(), svc.unclaimChunk(c.player()));
                refresh();
            });
            actions.put("toggle-open", c -> {
                TownCommands.report(plugin, c.player(), svc.setOpen(c.player(), !t.open()));
                refresh();
            });
        }
        if (!mayor) {
            actions.put("leave", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.leave", "Leave <town>?", c.player()))
                    .placeholders(Placeholders.of("town", t.name())).parent(this).onConfirm(p -> {
                        TownCommands.report(plugin, p, svc.leave(p));
                    }).open(c.player()));
        } else {
            actions.put("disband", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.disband", "Disband your town?", c.player()))
                    .placeholders(Placeholders.of("town", t.name())).parent(this).onConfirm(p -> TownCommands.report(plugin, p, svc.disband(p))).open(c.player()));
        }
        template.apply(this, ph, actions);
    }
}
