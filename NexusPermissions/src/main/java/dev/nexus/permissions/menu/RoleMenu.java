package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** One role: a button for each thing an owner changes (permissions, prefix, color, inheritance, members, weight, icon). */
public final class RoleMenu extends Menu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;

    public RoleMenu(NexusPermissions plugin, String role) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role")), role);
    }

    private RoleMenu(NexusPermissions plugin, MenuTemplate template, String role) {
        super(plugin, template.title(Placeholders.of("role", role)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.role = role;
        template.configure(this);
        permission("nexusperms.command.roles");
    }

    private Optional<Group> group() {
        return plugin.manager().group(role);
    }

    @Override
    protected void render() {
        Group g = group().orElse(null);
        if (g == null) {
            return;
        }
        Placeholders ph = RoleSupport.placeholders(plugin, g);
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("permissions", c -> new RolePluginsMenu(plugin, role).parent(this).open(c.player()));
        actions.put("prefix", this::prefix);
        actions.put("color", c -> new RoleColorsMenu(plugin, role).parent(this).open(c.player()));
        actions.put("inherits", c -> new RoleInheritsMenu(plugin, role).parent(this).open(c.player()));
        actions.put("members", c -> new RoleMembersMenu(plugin, role).parent(this).open(c.player()));
        actions.put("weight", this::weight);
        actions.put("display", this::display);
        actions.put("icon", this::icon);
        actions.put("delete", this::delete);
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.from(ItemBuilder.retype(new ItemStack(Material.NAME_TAG), RoleSupport.icon(g)))
                    .name("<#FFB86B><bold><display>", ph)
                    .lore(template.lines("header-lore"), ph).build());
        }
    }

    private void prefix(MenuClick click) {
        Player p = click.player();
        ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.prefix", this, text -> {
            String clearWord = plugin.messages().file().getString("clear-word", "clear");
            String value = text.equalsIgnoreCase(clearWord) ? "" : text;
            setPrefix(p, value);
            return false;
        });
    }

    /** Replaces the role's prefix (an empty value removes it) and comes back to this menu. */
    void setPrefix(Player p, String value) {
        int priority = group().map(Group::weight).orElse(0);
        var manager = plugin.manager();
        var cleared = manager.clearGroupNodes(role, "prefix.", PermNode.GLOBAL, PermNode.GLOBAL);
        var done = value.isEmpty() ? cleared : cleared.thenCompose(r -> manager.setGroupNode(role, PermNode.prefix(priority, value)));
        RoleSupport.apply(plugin, p, done, "meta.prefix", "group " + role, value, () -> open(p));
    }

    private void weight(MenuClick click) {
        Player p = click.player();
        ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.weight", this, text -> {
            int weight;
            try {
                weight = Integer.parseInt(text.strip());
            } catch (NumberFormatException e) {
                plugin.messages().send(p, "editor.bad-value");
                return true;
            }
            if (!RoleSupport.mayWeigh(plugin, p, role, weight)) {
                return false;
            }
            RoleSupport.apply(plugin, p, plugin.manager().setWeight(role, weight), "group.weight", "group " + role,
                    String.valueOf(weight), () -> open(p));
            return false;
        });
    }

    private void display(MenuClick click) {
        Player p = click.player();
        ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.display-name", this, text -> {
            String clearWord = plugin.messages().file().getString("clear-word", "clear");
            String value = text.equalsIgnoreCase(clearWord) ? null : text;
            RoleSupport.apply(plugin, p, plugin.manager().setDisplayName(role, value), "group.display", "group " + role,
                    value == null ? "-" : value, () -> open(p));
            return false;
        });
    }

    private void icon(MenuClick click) {
        Player p = click.player();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.messages().send(p, "roles.hold-item");
            return;
        }
        RoleSupport.apply(plugin, p, plugin.manager().setGroupNode(role, PermNode.meta("icon", hand.getType().name().toLowerCase(Locale.ROOT))),
                "meta.icon", "group " + role, hand.getType().name(), () -> open(p));
    }

    private void delete(MenuClick click) {
        if (role.equals(plugin.manager().settings().defaultGroup())) {
            PermsMenus.report(plugin, click.player(), dev.nexus.permissions.PermissionsManager.Result.IN_USE);
            return;
        }
        if (!RoleSupport.mayDrop(plugin, click.player(), role)) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm-roles.delete", "Delete the role <role>?"))
                .placeholders(Placeholders.of("role", role))
                .parent(this)
                .onConfirm(p -> RoleSupport.apply(plugin, p, plugin.manager().deleteGroup(role), "group.delete", role, "", () -> {
                    Menu back = parent() == null ? new RolesMenu(plugin) : parent();
                    back.open(p);
                }))
                .open(click.player());
    }
}
