package dev.nexus.origins.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.origins.NexusOrigins;
import dev.nexus.origins.Origin;
import dev.nexus.origins.OriginEditor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/** Admin: every origin in origins.yml (also turned-off ones), plus a button to create one. Click one to edit it. */
public final class EditorMenu extends PaginatedMenu {

    private final NexusOrigins plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public EditorMenu(NexusOrigins plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), viewer);
    }

    private EditorMenu(NexusOrigins plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
        permission(OriginEditor.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        var root = plugin.originsFile().getSection("origins");
        if (root == null) {
            return out;
        }
        var msgs = plugin.messages().file();
        for (String id : root.getKeys(false)) {
            Origin o = plugin.catalog().get(id);
            boolean on = plugin.editor().isEnabled(id);
            Placeholders ph = Placeholders.create().parsed("origin", root.getString(id + ".name", id)).add("origin_id", id)
                    .add("abilities", plugin.editor().abilities(id).size()).add("attributes", plugin.editor().attributes(id).size())
                    .parsed("state", msgs.getString(on ? (o == null ? "editor.state-invalid" : "editor.state-on") : "editor.state-off", ""));
            Material icon = o != null ? o.icon() : Material.BARRIER;
            out.add(MenuItem.of(ItemBuilder.retype(template.item("origin-item", ph), icon),
                    c -> new OriginEditMenu(plugin, id).parent(this).open(viewer)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of("new-origin", c -> ask(plugin, viewer, "editor.prompt-new-origin", this, text -> {
            String id = text.trim().toLowerCase(java.util.Locale.ROOT);
            if (plugin.editor().create(id)) {
                plugin.messages().send(viewer, "editor.created", Placeholders.of("origin", id));
                new OriginEditMenu(plugin, id).parent(this).open(viewer);
                return false;
            }
            plugin.messages().send(viewer, "editor.bad-value");
            return true;
        })));
    }

    /** See {@link dev.nexus.menus.ChatPrompt#ask}. */
    static void ask(NexusOrigins plugin, Player player, String promptKey, Menu back, java.util.function.Predicate<String> onText) {
        dev.nexus.menus.ChatPrompt.ask(plugin, plugin.messages(), player, promptKey, back, onText);
    }

    /** See {@link dev.nexus.menus.ChatPrompt#askValue}. */
    static void askValue(NexusOrigins plugin, Player player, String promptKey, Menu back, java.util.function.Function<String, Boolean> save) {
        dev.nexus.menus.ChatPrompt.askValue(plugin, plugin.messages(), player, promptKey, back, save);
    }
}
