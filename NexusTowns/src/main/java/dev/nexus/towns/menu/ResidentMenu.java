package dev.nexus.towns.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.towns.NexusTowns;
import dev.nexus.towns.Town;
import dev.nexus.towns.TownService;
import dev.nexus.towns.command.TownCommands;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Promote, demote, remove or hand over the town for one resident. Only the buttons the viewer's role allows appear. */
public final class ResidentMenu extends Menu {

    private final NexusTowns plugin;
    private final UUID target;
    private final MenuTemplate template;

    public ResidentMenu(NexusTowns plugin, UUID target) {
        this(plugin, target, MenuTemplate.from(plugin.menus().getSection("resident")));
    }

    private ResidentMenu(NexusTowns plugin, UUID target, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.target = target;
        this.template = template;
        template.titleWith(p -> {
            Town t = plugin.service().town(p.getUniqueId());
            Town.Resident r = t == null ? null : t.resident(target);
            return Placeholders.of("player", r == null ? "-" : r.name());
        });
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        TownService svc = plugin.service();
        Town t = viewer == null ? null : svc.town(viewer.getUniqueId());
        Town.Resident r = t == null ? null : t.resident(target);
        if (r == null) {
            template.apply(this, Placeholders.of("player", "-"), Map.of());
            return;
        }
        Town.Role mine = t.roleOf(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("player", r.name()).add("role", r.role().name().toLowerCase());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        boolean mayor = mine == Town.Role.MAYOR;
        if (mayor && r.role() == Town.Role.RESIDENT) {
            actions.put("promote", c -> {
                TownCommands.report(plugin, c.player(), svc.setRole(c.player(), target, Town.Role.ASSISTANT));
                refresh();
            });
        }
        if (mayor && r.role() == Town.Role.ASSISTANT) {
            actions.put("demote", c -> {
                TownCommands.report(plugin, c.player(), svc.setRole(c.player(), target, Town.Role.RESIDENT));
                refresh();
            });
        }
        if (mine.atLeast(Town.Role.ASSISTANT) && r.role().ordinal() < mine.ordinal()) {
            actions.put("kick", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.kick", "Remove <player>?", c.player()))
                    .placeholders(ph).parent(this).onConfirm(p -> {
                        TownCommands.report(plugin, p, svc.kick(p, target));
                        p.closeInventory();
                        new ResidentsMenu(plugin).parent(parent() == null ? null : parent().parent()).open(p);
                    }).open(c.player()));
        }
        if (mayor) {
            actions.put("transfer", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.transfer", "Make <player> the mayor?", c.player()))
                    .placeholders(ph).parent(this).onConfirm(p -> {
                        TownCommands.report(plugin, p, svc.transfer(p, target));
                        p.closeInventory();
                    }).open(c.player()));
        }
        template.apply(this, ph, actions);
    }
}
