package dev.nexus.structures.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.TemplateLibrary;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every template with its size and what it holds; a click opens it. */
public final class TemplateBrowser extends PaginatedMenu {

    private final NexusStructures plugin;
    private final MenuTemplate template;

    public TemplateBrowser(NexusStructures plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("browser")));
    }

    private TemplateBrowser(NexusStructures plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    static Placeholders describe(TemplateLibrary.Loaded l) {
        return Placeholders.create().parsed("name", l.meta().name()).add("id", l.id()).parsed("description", l.meta().description())
                .add("size", l.template().sizeX() + "x" + l.template().sizeY() + "x" + l.template().sizeZ()).add("blocks", l.template().solidCount())
                .add("category", l.meta().category()).add("loot", l.meta().loot().size()).add("mobs", l.meta().mobs().size())
                .add("pois", l.meta().pois().size());
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (TemplateLibrary.Loaded l : plugin.service().templates().all()) {
            if (!matches(l.id(), l.meta().name(), l.meta().category())) {
                continue;
            }
            Material icon = l.meta().icon() == null || !l.meta().icon().isItem() ? Material.STRUCTURE_BLOCK : l.meta().icon();
            var stack = ItemBuilder.retype(template.item("entry-item", describe(l)), icon);
            out.add(MenuItem.of(stack, click -> new TemplateMenu(plugin, l.id()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
