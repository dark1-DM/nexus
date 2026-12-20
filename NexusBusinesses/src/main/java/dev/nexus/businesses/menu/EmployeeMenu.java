package dev.nexus.businesses.menu;

import dev.nexus.businesses.Amounts;
import dev.nexus.businesses.Business;
import dev.nexus.businesses.BusinessService;
import dev.nexus.businesses.NexusBusinesses;
import dev.nexus.businesses.Result;
import dev.nexus.businesses.command.BusinessCommands;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Set the salary of one employee or fire them. Owner only. */
public final class EmployeeMenu extends Menu {

    private final NexusBusinesses plugin;
    private final UUID target;
    private final MenuTemplate template;

    public EmployeeMenu(NexusBusinesses plugin, UUID target) {
        this(plugin, target, MenuTemplate.from(plugin.menus().getSection("employee")));
    }

    private EmployeeMenu(NexusBusinesses plugin, UUID target, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.target = target;
        this.template = template;
        template.titleWith(p -> {
            Business b = plugin.service().of(p.getUniqueId());
            Business.Employee e = b == null ? null : b.employees().get(target);
            return Placeholders.of("player", e == null ? "-" : e.name());
        });
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        BusinessService svc = plugin.service();
        Business b = viewer == null ? null : svc.of(viewer.getUniqueId());
        Business.Employee e = b == null ? null : b.employees().get(target);
        if (e == null || !b.owner().equals(viewer.getUniqueId())) {
            template.apply(this, Placeholders.of("player", "-", "salary", "-"), Map.of());
            return;
        }
        Placeholders ph = Placeholders.create().add("player", e.name()).add("salary", e.salaryCents() > 0 ? Amounts.format(e.salaryCents()) : "none");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("salary", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.salary", this, text -> {
            var cents = text.trim().equals("0") ? java.util.OptionalLong.of(0) : Amounts.parse(text);
            BusinessCommands.report(plugin, c.player(), cents.isEmpty() ? Result.BAD_AMOUNT : svc.setSalary(c.player(), target, cents.getAsLong()));
            return true;
        }));
        actions.put("fire", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.fire", "Fire <player>?", c.player()))
                .placeholders(ph).parent(this).onConfirm(p -> {
                    BusinessCommands.report(plugin, p, svc.fire(p, target));
                    p.closeInventory();
                }).open(c.player()));
        template.apply(this, ph, actions);
    }
}
