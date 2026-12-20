package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.User;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** The roles panel: every role with its weight, prefix and members, strongest first. */
public final class RolesMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;

    public RolesMenu(NexusPermissions plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("roles")));
    }

    private RolesMenu(NexusPermissions plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusperms.command.roles");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Group g : RoleSupport.sorted(plugin)) {
            Placeholders ph = RoleSupport.placeholders(plugin, g);
            ItemBuilder item = ItemBuilder.from(ItemBuilder.retype(template.item("role-item", ph), RoleSupport.icon(g)));
            if (g.name().equals(plugin.manager().settings().defaultGroup())) {
                item.addLore(template.lines("default-lines"), ph);
            }
            out.add(MenuItem.of(item.build(), click -> new RoleMenu(plugin, g.name()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("new-role", c -> new RoleTemplatesMenu(plugin).parent(this).open(c.player()));
        actions.put("find-player", this::findPlayer);
        template.apply(this, Placeholders.of("roles", plugin.manager().groups().size()), actions);
    }

    private void findPlayer(MenuClick click) {
        Player p = click.player();
        ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.find-player", this, text -> {
            String who = text.strip();
            plugin.manager().resolve(who)
                    .thenCompose(id -> id.isEmpty() ? CompletableFuture.completedFuture(Optional.<User>empty())
                            : plugin.manager().lookup(id.get()))
                    .whenComplete((u, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                        if (!p.isOnline()) {
                            return;
                        }
                        if (e != null || u == null || u.isEmpty()) {
                            plugin.messages().send(p, e != null ? "error.failed" : "error.unknown-player", Placeholders.of("player", who));
                            open(p);
                            return;
                        }
                        PermsMenus.openUser(plugin, p, u.get());
                    }));
            return false;
        });
    }
}
