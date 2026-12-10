package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Sections other Nexus plugins registered through {@code Nexus.api().adminSections()} (API 10). */
public final class SectionsMenu extends PaginatedMenu {

    private final NexusAdmin plugin;
    private final MenuTemplate template;

    public SectionsMenu(NexusAdmin plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("menus.sections")));
    }

    private SectionsMenu(NexusAdmin plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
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
        var viewer = viewer();
        if (viewer == null) {
            return out;
        }
        for (AdminSection s : plugin.nexus().adminSections().visibleTo(viewer)) {
            Placeholders ph = Placeholders.create().add("title", s.title()).add("description", s.description() == null ? "" : s.description())
                    .add("owner", s.owner());
            ItemStack stack = template.item("section", ph).withType(s.icon());
            out.add(MenuItem.of(stack, click -> {
                click.player().closeInventory();
                s.open().accept(click.player());
            }));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
