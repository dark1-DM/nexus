package dev.nexus.cooking.menu;

import dev.nexus.cooking.Defs;
import dev.nexus.cooking.NexusCooking;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Recipes the player may see. Hidden ones appear once learned from a book or cooked. */
public final class RecipeBookMenu extends PaginatedMenu {

    private final NexusCooking plugin;
    private final MenuTemplate template;
    private final Set<String> known;

    public RecipeBookMenu(NexusCooking plugin, Set<String> known) {
        this(plugin, known, MenuTemplate.from(plugin.menus().getSection("book")));
    }

    private RecipeBookMenu(NexusCooking plugin, Set<String> known, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.known = known;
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
        for (Defs.Recipe r : plugin.service().recipes().values()) {
            boolean found = known.contains(r.id());
            if (r.hidden() && !found) {
                if (plugin.service().settings().showHiddenHints()) {
                    out.add(MenuItem.display(template.item("hidden-item", null)));
                }
                continue;
            }
            Defs.Dish d = plugin.service().dishes().get(r.dish());
            StringBuilder lines = new StringBuilder();
            for (var e : r.ingredients().entrySet()) {
                int i = e.getKey().indexOf(':');
                lines.append(lines.length() == 0 ? "" : ", ").append(e.getValue()).append("x ").append(e.getKey().substring(i + 1).toLowerCase().replace('_', ' '));
            }
            Placeholders ph = Placeholders.create().add("name", r.name()).add("station", r.station().name().toLowerCase()).add("ingredients", lines.toString())
                    .add("seconds", r.seconds()).add("yield", r.yield()).add("tool", r.tool() == null ? "none" : r.tool().name().toLowerCase().replace('_', ' '))
                    .parsed("kind", r.feast() ? "<#FFB84D>Feast, one portion per click" : "<gray>Portions are all handed out at once")
                    .parsed("state", found ? "<#5CE1A0>Cooked before" : "<gray>Not cooked yet");
            out.add(MenuItem.display(ItemBuilder.retype(template.item("recipe-item", ph), d == null ? org.bukkit.Material.BREAD : d.item())));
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
