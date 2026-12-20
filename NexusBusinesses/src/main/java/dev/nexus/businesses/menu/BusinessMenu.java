package dev.nexus.businesses.menu;

import dev.nexus.businesses.Amounts;
import dev.nexus.businesses.Business;
import dev.nexus.businesses.BusinessService;
import dev.nexus.businesses.NexusBusinesses;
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
import java.util.function.Consumer;

/** Business hub: facts and the buttons for employees, funds, hiring and leaving or closing. Owner-only buttons are hidden from employees. */
public final class BusinessMenu extends Menu {

    private final NexusBusinesses plugin;
    private final MenuTemplate template;
    private volatile long balance;

    public BusinessMenu(NexusBusinesses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("business")));
    }

    private BusinessMenu(NexusBusinesses plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.titleWith(p -> {
            Business b = plugin.service().of(p.getUniqueId());
            return Placeholders.of("business", b == null ? "-" : b.name());
        });
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        Business b = plugin.service().of(player.getUniqueId());
        if (b == null) {
            return;
        }
        plugin.service().balance(b).thenAccept(v -> {
            balance = v;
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
        BusinessService svc = plugin.service();
        Business b = viewer == null ? null : svc.of(viewer.getUniqueId());
        if (b == null) {
            template.apply(this, Placeholders.of("business", "-"), Map.of());
            return;
        }
        boolean owner = b.owner().equals(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("business", b.name()).add("owner", b.ownerName()).add("employees", String.valueOf(b.employees().size()))
                .add("max", String.valueOf(svc.settings().maxEmployees())).add("balance", Amounts.format(balance)).add("turnover", Amounts.format(b.turnoverCents()))
                .add("hiring", b.hiring() ? "open to applicants" : "by invite only");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("employees", c -> new EmployeesMenu(plugin).parent(this).open(c.player()));
        actions.put("funds", c -> new FundsMenu(plugin).parent(this).open(c.player()));
        actions.put("list", c -> new BusinessesMenu(plugin).parent(this).open(c.player()));
        if (owner) {
            actions.put("toggle-hiring", c -> {
                BusinessCommands.report(plugin, c.player(), svc.setHiring(c.player(), !b.hiring()));
                refresh();
            });
            actions.put("close-business", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.disband", "Close <business>?", c.player()))
                    .placeholders(Placeholders.of("business", b.name())).parent(this).onConfirm(p -> BusinessCommands.report(plugin, p, svc.disband(p))).open(c.player()));
        } else {
            actions.put("leave", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.leave", "Leave <business>?", c.player()))
                    .placeholders(Placeholders.of("business", b.name())).parent(this).onConfirm(p -> BusinessCommands.report(plugin, p, svc.leave(p))).open(c.player()));
        }
        template.apply(this, ph, actions);
    }
}
