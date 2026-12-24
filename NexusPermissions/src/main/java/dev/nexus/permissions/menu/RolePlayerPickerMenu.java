package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.PermNode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Online players who do not have the role yet; one click gives it to them. */
public final class RolePlayerPickerMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;

    public RolePlayerPickerMenu(NexusPermissions plugin, String role) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-player-picker")), role);
    }

    private RolePlayerPickerMenu(NexusPermissions plugin, MenuTemplate template, String role) {
        super(plugin, template.title(Placeholders.of("role", role)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.role = role;
        template.configure(this);
        permission("nexusperms.command.roles");
    }

    /** Gives a player the role as a direct parent, tells the admin and records it. */
    static void give(NexusPermissions plugin, Player admin, UUID target, String name, String role, Runnable then) {
        if (!RoleSupport.mayHandOut(plugin, admin, role)) {
            if (then != null) {
                then.run();
            }
            return;
        }
        RoleSupport.apply(plugin, admin, plugin.manager().setUserNode(target, PermNode.parent(role)), "role.member.add", name,
                role, () -> {
                    plugin.messages().send(admin, "roles.member-added", Placeholders.of("player", name, "role", role));
                    if (then != null) {
                        then.run();
                    }
                });
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
        for (Player target : online) {
            var user = plugin.manager().user(target.getUniqueId());
            if (user.isEmpty() || RoleSupport.directMember(user.get(), role)) {
                continue;
            }
            String roles = String.join(", ", user.get().nodes().stream().filter(PermNode::isGroup).map(PermNode::groupName).sorted().toList());
            Placeholders ph = Placeholders.create().add("role", role).add("player", target.getName())
                    .add("roles", roles.isEmpty() ? plugin.manager().settings().defaultGroup() : roles);
            var stack = ItemBuilder.from(template.item("player-item", ph)).skullOwner(target).build();
            out.add(MenuItem.of(stack, click -> give(plugin, click.player(), target.getUniqueId(), target.getName(), role,
                    () -> parent().open(click.player()))));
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
