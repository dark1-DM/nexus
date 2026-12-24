package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.PermNode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Players who have the role directly. Online players are listed; any player can be added by name. */
public final class RoleMembersMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;

    public RoleMembersMenu(NexusPermissions plugin, String role) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-members")), role);
    }

    private RoleMembersMenu(NexusPermissions plugin, MenuTemplate template, String role) {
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
        for (Player member : RoleSupport.onlineMembers(plugin, role)) {
            Placeholders ph = Placeholders.create().add("role", role).add("player", member.getName());
            var stack = ItemBuilder.from(template.item("member-item", ph)).skullOwner(member).build();
            out.add(MenuItem.of(stack, click -> confirmRemove(click.player(), member.getUniqueId(), member.getName())));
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
        actions.put("add-member", c -> new RolePlayerPickerMenu(plugin, role).parent(this).open(c.player()));
        actions.put("type-member", this::typeMember);
        template.apply(this, Placeholders.of("role", role), actions);
    }

    private void confirmRemove(Player admin, UUID uuid, String name) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm-roles.remove-member", "Remove <player> from <role>?"))
                .placeholders(Placeholders.of("player", name, "role", role))
                .parent(this)
                .onConfirm(p -> {
                    if (!RoleSupport.mayDrop(plugin, p, role)) {
                        return;
                    }
                    RoleSupport.apply(plugin, p, plugin.manager().unsetUserNode(uuid, PermNode.parent(role)),
                            "role.member.remove", name, role, () -> {
                                plugin.messages().send(p, "roles.member-removed", Placeholders.of("player", name, "role", role));
                                open(p);
                            });
                })
                .open(admin);
    }

    private void typeMember(MenuClick click) {
        Player p = click.player();
        ChatPrompt.ask(plugin, plugin.messages(), p, "roles.prompt-member", this, text -> {
            String who = text.strip();
            plugin.manager().resolve(who).whenComplete((id, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) {
                    return;
                }
                if (e != null || id == null || id.isEmpty()) {
                    plugin.messages().send(p, "roles.unknown-player", Placeholders.of("player", who));
                    open(p);
                    return;
                }
                RolePlayerPickerMenu.give(plugin, p, id.get(), who, role, () -> open(p));
            }));
            return false;
        });
    }
}
