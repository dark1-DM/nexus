package dev.nexus.crates.menu.editor;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Crate;
import dev.nexus.crates.NexusCrates;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Crate editor start page: every crate (click to edit) and a button to create one. Plugin action: create. */
public final class CrateListEditorMenu extends PaginatedMenu {

    private final NexusCrates plugin;
    private final MenuTemplate template;

    public CrateListEditorMenu(NexusCrates plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")));
    }

    private CrateListEditorMenu(NexusCrates plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission(EditorMenus.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Crate crate : plugin.catalog().all()) {
            Placeholders ph = CrateEditorMenu.placeholders(plugin, crate);
            out.add(MenuItem.of(ItemBuilder.from(crate.icon()).name(crate.displayName())
                    .addLore(template.section().getStringList("crate-lore"), ph).build(),
                    click -> new CrateEditorMenu(plugin, crate.id()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("count", plugin.catalog().all().size()), Map.of(
                "create", click -> EditorMenus.ask(plugin, click.player(), "crate-id", text -> {
                    String id = text.toLowerCase(Locale.ROOT);
                    if (!plugin.catalog().create(id)) {
                        return false;
                    }
                    plugin.nexus().audit().record(click.player(), plugin, "crate.create", id, "");
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            new CrateEditorMenu(plugin, id).parent(new CrateListEditorMenu(plugin)).open(click.player()));
                    return true;
                }, this)));
    }
}
