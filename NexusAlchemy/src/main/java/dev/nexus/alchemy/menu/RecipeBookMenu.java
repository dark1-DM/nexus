package dev.nexus.alchemy.menu;

import dev.nexus.alchemy.AlchemyService;
import dev.nexus.alchemy.Defs;
import dev.nexus.alchemy.NexusAlchemy;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The recipes a player has found. Hidden recipes only show once discovered; the rest list their ingredients. */
public final class RecipeBookMenu extends PaginatedMenu {

    private final NexusAlchemy plugin;
    private final MenuTemplate template;
    private final Set<String> known;

    public RecipeBookMenu(NexusAlchemy plugin, Set<String> known) {
        this(plugin, known, MenuTemplate.from(plugin.menus().getSection("book")));
    }

    private RecipeBookMenu(NexusAlchemy plugin, Set<String> known, MenuTemplate template) {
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
        AlchemyService s = plugin.service();
        List<MenuItem> out = new ArrayList<>();
        for (Defs.RecipeDef r : s.recipes().values()) {
            boolean found = known.contains(r.id());
            if (r.hidden() && !found) {
                if (s.settings().showHiddenHints()) {
                    out.add(MenuItem.display(template.item("hidden-item", null)));
                }
                continue;
            }
            Defs.PotionDef pd = s.potions().get(r.potion());
            StringBuilder lines = new StringBuilder();
            for (var e : r.ingredients().entrySet()) {
                lines.append(lines.length() == 0 ? "" : ", ").append(e.getValue()).append("x ").append(name(e.getKey()));
            }
            Placeholders ph = Placeholders.create().add("name", r.name()).add("ingredients", lines.toString()).add("seconds", r.seconds()).add("flasks", r.flasks())
                    .add("doses", pd == null ? 0 : pd.doses()).parsed("state", found ? "<#5CE1A0>Brewed before" : "<gray>Not brewed yet");
            out.add(MenuItem.display(ItemBuilder.retype(template.item("recipe-item", ph), Material.POTION)));
        }
        return out;
    }

    private String name(String ref) {
        int i = ref.indexOf(':');
        String kind = ref.substring(0, i);
        String id = ref.substring(i + 1);
        if (kind.equals("alchemy")) {
            var d = plugin.service().ingredients().get(id);
            return d == null ? id : d.name();
        }
        return id.toLowerCase().replace('_', ' ');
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
