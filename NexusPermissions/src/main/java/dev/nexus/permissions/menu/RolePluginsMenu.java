package dev.nexus.permissions.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** The first step of the permission picker: the plugins (permission prefixes) with how much of each the role has. */
public final class RolePluginsMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;

    public RolePluginsMenu(NexusPermissions plugin, String role) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-plugins")), role);
    }

    private RolePluginsMenu(NexusPermissions plugin, MenuTemplate template, String role) {
        super(plugin, template.title(Placeholders.of("role", role)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.role = role;
        template.configure(this);
        permission("nexusperms.command.roles");
    }

    /** The part of a permission before its first dot (the whole name when there is no dot). */
    static String namespace(String key) {
        int dot = key.indexOf('.');
        return dot < 0 ? key : key.substring(0, dot);
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Map<String, Integer> totals = new TreeMap<>();
        for (String key : plugin.manager().knownPermissions()) {
            totals.merge(namespace(key), 1, Integer::sum);
        }
        Group g = plugin.manager().group(role).orElse(null);
        List<MenuItem> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : totals.entrySet()) {
            String ns = e.getKey();
            if (!matches(ns)) {
                continue;
            }
            long allowed = 0;
            long denied = 0;
            if (g != null) {
                for (PermNode n : g.nodes()) {
                    if (n.isPermission() && namespace(n.key()).equals(ns)) {
                        if (n.value()) {
                            allowed++;
                        } else {
                            denied++;
                        }
                    }
                }
            }
            Placeholders ph = Placeholders.create().add("namespace", ns).add("total", e.getValue()).add("allowed", allowed)
                    .add("denied", denied).add("role", role);
            var stack = template.item("namespace-item", ph);
            if (ns.startsWith("nexus")) {
                stack = dev.nexus.core.item.ItemBuilder.retype(stack, Material.ENDER_CHEST);
            }
            out.add(MenuItem.of(stack, click -> new RolePermissionsMenu(plugin, role, ns).parent(this).open(click.player())));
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

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
