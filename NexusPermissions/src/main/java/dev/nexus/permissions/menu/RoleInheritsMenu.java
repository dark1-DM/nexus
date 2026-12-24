package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Choose which other roles this role gets its permissions from. */
public final class RoleInheritsMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;

    public RoleInheritsMenu(NexusPermissions plugin, String role) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-inherits")), role);
    }

    private RoleInheritsMenu(NexusPermissions plugin, MenuTemplate template, String role) {
        super(plugin, template.title(Placeholders.of("role", role)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.role = role;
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
        Group self = plugin.manager().group(role).orElse(null);
        if (self == null) {
            return out;
        }
        List<String> parents = RoleSupport.parents(self);
        for (Group target : RoleSupport.sorted(plugin)) {
            if (target.name().equals(role)) {
                continue;
            }
            boolean on = parents.contains(target.name());
            Placeholders ph = Placeholders.create().add("role", role).add("target", target.name())
                    .parsed("display", target.display()).add("weight", target.weight());
            var stack = ItemBuilder.from(ItemBuilder.retype(template.item(on ? "on-item" : "off-item", ph), RoleSupport.icon(target)))
                    .glow(on).build();
            out.add(MenuItem.of(stack, click -> {
                if (on ? !RoleSupport.mayDrop(plugin, click.player(), target.name()) : !RoleSupport.mayHandOut(plugin, click.player(), target.name())) {
                    return;
                }
                var change = on ? plugin.manager().unsetGroupNode(role, PermNode.parent(target.name()))
                        : plugin.manager().setGroupNode(role, PermNode.parent(target.name()));
                RoleSupport.apply(plugin, click.player(), change, on ? "parent.remove" : "parent.add", "group " + role,
                        target.name(), () -> open(click.player()));
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("role", role), Map.of());
    }
}
