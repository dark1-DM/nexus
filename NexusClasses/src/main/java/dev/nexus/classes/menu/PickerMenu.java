package dev.nexus.classes.menu;

import dev.nexus.classes.ClassDef;
import dev.nexus.classes.ClassService;
import dev.nexus.classes.NexusClasses;
import dev.nexus.classes.PlayerClass;
import dev.nexus.classes.command.ClassCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** All classes with role, price and what the viewer already has in them; a click asks for confirmation. */
public final class PickerMenu extends PaginatedMenu {

    private final NexusClasses plugin;
    private final MenuTemplate template;

    public PickerMenu(NexusClasses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("picker")));
    }

    private PickerMenu(NexusClasses plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        ClassService svc = plugin.service();
        PlayerClass data = viewer == null ? null : svc.data(viewer.getUniqueId());
        for (ClassDef def : svc.catalog().all()) {
            PlayerClass.Progress owned = data == null ? null : data.progress.get(def.id());
            boolean current = data != null && def.id().equals(data.current);
            String state = current ? template.text("state-current", "Your class") : owned != null
                    ? template.text("state-owned", "Level <level>, free to switch back") : template.text("state-new", "Costs <price>");
            Placeholders ph = Placeholders.create().parsed("class", def.name()).add("role", def.role().name().toLowerCase(Locale.ROOT))
                    .parsed("description", def.description()).add("price", plugin.nexus().economy().format(def.price()))
                    .add("max_level", def.maxLevel()).add("level", owned == null ? 1 : owned.level)
                    .add("abilities", (int) def.abilities().stream().filter(a -> a.spec().isEmpty()).count()).add("specs", def.specs().size())
                    .add("spec_level", def.specLevel()).add("state", state.replace("<level>", String.valueOf(owned == null ? 1 : owned.level))
                            .replace("<price>", plugin.nexus().economy().format(def.price())));
            var stack = ItemBuilder.retype(template.item("entry-item", ph), def.icon());
            if (current) {
                stack = ItemBuilder.from(stack).glow(true).build();
            }
            out.add(MenuItem.of(stack, click -> {
                if (def.id().equals(data == null ? null : data.current)) {
                    return;
                }
                ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.choose", "Become <class>?", click.player()))
                        .placeholders(Placeholders.create().parsed("class", def.name()).add("price", owned == null ? plugin.nexus().economy().format(def.price()) : "0"))
                        .parent(this).onConfirm(p -> ClassCommands.report(plugin, p, svc.choose(p, def.id(), false), def.name())).open(click.player());
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
