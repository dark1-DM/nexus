package dev.nexus.items.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.items.CustomItem;
import dev.nexus.items.ItemEditor;
import dev.nexus.items.NexusItems;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Admin: every item in items.yml (also turned-off ones) and buttons to create one (from the held item if any). */
public final class EditorMenu extends PaginatedMenu {

    private final NexusItems plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public EditorMenu(NexusItems plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), viewer);
    }

    private EditorMenu(NexusItems plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
        permission(ItemEditor.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        var msgs = plugin.messages().file();
        for (String id : plugin.editor().ids()) {
            CustomItem item = plugin.catalog().get(id);
            boolean on = plugin.editor().isEnabled(id);
            Placeholders ph = Placeholders.create().parsed("item", plugin.editor().get(id, "name", id)).add("item_id", id)
                    .add("abilities", plugin.editor().abilities(id).size()).add("attributes", plugin.editor().attributes(id).size())
                    .parsed("state", msgs.getString(on ? (item == null ? "editor.state-invalid" : "editor.state-on") : "editor.state-off", ""));
            ItemStack icon = template.item("item-entry", ph);
            Material m = item != null ? item.material() : Material.BARRIER;
            out.add(MenuItem.of(ItemBuilder.retype(icon, m), c -> new ItemEditMenu(plugin, id).parent(this).open(viewer)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of("new-item", c -> {
            ItemStack held = viewer.getInventory().getItemInMainHand().clone();
            ChatPrompt.ask(plugin, plugin.messages(), viewer, "editor.prompt-new-item", this, text -> {
                String id = text.trim().toLowerCase(Locale.ROOT);
                boolean ok = held.getType().isAir() ? plugin.editor().create(id, Material.PAPER) : plugin.editor().createFrom(id, held);
                if (ok) {
                    plugin.messages().send(viewer, "editor.created", Placeholders.of("item", id));
                    new ItemEditMenu(plugin, id).parent(this).open(viewer);
                    return false;
                }
                plugin.messages().send(viewer, "editor.bad-value");
                return true;
            });
        }));
    }
}
