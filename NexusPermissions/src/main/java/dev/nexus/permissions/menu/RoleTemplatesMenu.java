package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.roles.RoleTemplates;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pick a template (or a blank role) for a new role, then type its name. */
public final class RoleTemplatesMenu extends PaginatedMenu {

    private final NexusPermissions plugin;
    private final MenuTemplate template;

    public RoleTemplatesMenu(NexusPermissions plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-templates")));
    }

    private RoleTemplatesMenu(NexusPermissions plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusperms.command.group");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        out.add(MenuItem.of(template.item("blank-item", Placeholders.create()), click -> ask(click.player(), null)));
        for (RoleTemplates.Template t : plugin.roleTemplates().all()) {
            Placeholders ph = Placeholders.create().add("id", t.id()).parsed("name", t.name()).add("weight", t.weight())
                    .add("prefix", t.prefix().isBlank() ? "-" : RoleSupport.plain(t.prefix()))
                    .add("count", RoleTemplates.nodes(t, plugin.manager()).size());
            ItemBuilder item = ItemBuilder.from(ItemBuilder.retype(template.item("template-item", ph), t.icon()))
                    .addLore(t.description(), ph);
            out.add(MenuItem.of(item.build(), click -> ask(click.player(), t)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }

    private void ask(Player p, RoleTemplates.Template picked) {
        ChatPrompt.ask(plugin, plugin.messages(), p, "roles.prompt-name", this, text -> {
            String name = RoleSupport.key(text);
            if (!Group.validName(name)) {
                plugin.messages().send(p, "result.invalid-name");
                return true;
            }
            var refused = RoleTemplates.refused(picked, plugin.manager(), plugin.roleGuard(), p);
            if (!refused.isEmpty()) {
                RoleSupport.refuseTemplate(plugin, p, picked.name(), refused);
                return false;
            }
            if (!RoleSupport.mayWeigh(plugin, p, null, picked == null ? 0 : picked.weight())) {
                return false;
            }
            var future = RoleTemplates.create(plugin.manager(), name, picked);
            RoleSupport.apply(plugin, p, future, "role.create", name, picked == null ? "blank" : "template " + picked.id(), () -> {
                if (plugin.manager().group(name).isPresent()) {
                    new RoleMenu(plugin, name).parent(parent()).open(p);
                } else {
                    open(p);
                }
            });
            return false;
        });
    }
}
