package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.PermissionsManager.Result;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.roles.RoleGuard;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/** The permissions of one plugin for a role. Clicking one cycles it: allow, deny, not set. */
public final class RolePermissionsMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;
    private final String namespace;

    public RolePermissionsMenu(NexusPermissions plugin, String role, String namespace) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-permissions")), role, namespace);
    }

    private RolePermissionsMenu(NexusPermissions plugin, MenuTemplate template, String role, String namespace) {
        super(plugin, template.title(Placeholders.of("role", role, "namespace", namespace)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.role = role;
        this.namespace = namespace;
        template.configure(this);
        permission("nexusperms.command.roles");
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    private Optional<PermNode> own(String key) {
        return plugin.manager().group(role).flatMap(g -> g.nodes().stream()
                .filter(n -> n.isPermission() && n.key().equals(key) && n.server().equals(PermNode.GLOBAL) && n.world().equals(PermNode.GLOBAL)
                        && !n.isTemporary()).findFirst());
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (String key : new TreeSet<>(plugin.manager().knownPermissions())) {
            if (!RolePluginsMenu.namespace(key).equals(namespace) || !matches(key)) {
                continue;
            }
            Permission declared = Bukkit.getPluginManager().getPermission(key);
            String description = declared == null || declared.getDescription().isBlank() ? "-" : declared.getDescription();
            Optional<PermNode> node = own(key);
            String kind = node.isEmpty() ? "unset-item" : node.get().value() ? "allow-item" : "deny-item";
            Placeholders ph = Placeholders.create().add("node", key).add("description", description);
            ItemBuilder item = ItemBuilder.from(template.item(kind, ph));
            String via = node.isEmpty() ? inheritedFrom(key) : null;
            if (via != null) {
                item.addLore(template.lines("inherited-lines"), ph.add("via", via));
            }
            out.add(MenuItem.of(item.build(), click -> cycle(click.player(), key, node)));
        }
        return out;
    }

    /** Name of an inherited role that sets this permission, or null. */
    private String inheritedFrom(String key) {
        Group g = plugin.manager().group(role).orElse(null);
        if (g == null) {
            return null;
        }
        for (String parent : RoleSupport.parents(g)) {
            if (plugin.manager().calculateGroup(parent, "world").permissions().containsKey(key)) {
                return parent;
            }
        }
        return null;
    }

    private void cycle(Player p, String key, Optional<PermNode> current) {
        CompletableFuture<Result> change;
        String state;
        if (current.isEmpty()) {
            RoleGuard.Reason refused = plugin.roleGuard().check(p, PermNode.of(key, true));
            if (refused != null) {
                RoleSupport.refuse(plugin, p, key, refused);
                return;
            }
            change = plugin.manager().setGroupNode(role, PermNode.of(key, true));
            state = "allow";
        } else if (current.get().value()) {
            change = plugin.manager().setGroupNode(role, PermNode.of(key, false));
            state = "deny";
        } else {
            // Taking a denial away can hand the permission out again (a parent role may allow it), so it is checked like an allow.
            RoleGuard.Reason refused = plugin.roleGuard().check(p, PermNode.of(key, true));
            if (refused != null) {
                plugin.messages().send(p, "roles.escalation-unset", Placeholders.of("node", key));
                return;
            }
            change = plugin.manager().unsetGroupNode(role, current.get());
            state = "unset";
        }
        RoleSupport.apply(plugin, p, change, "node.set", "group " + role, key + " " + state, () -> open(p));
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        String wildcard = namespace + ".*";
        Optional<PermNode> node = own(wildcard);
        String text = node.isEmpty() ? plugin.messages().file().getString("roles.state-unset", "not set")
                : plugin.messages().file().getString(node.get().value() ? "roles.state-allow" : "roles.state-deny", "-");
        Map<String, java.util.function.Consumer<MenuClick>> actions = Map.of("toggle-all", c -> cycle(c.player(), wildcard, node));
        template.apply(this, Placeholders.create().add("role", role).add("namespace", namespace).add("wildcard", text), actions);
    }
}
