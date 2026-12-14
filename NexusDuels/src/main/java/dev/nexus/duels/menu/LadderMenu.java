package dev.nexus.duels.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.duels.DuelStore;
import dev.nexus.duels.NexusDuels;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The ranked ladder, best rating first. */
public final class LadderMenu extends PaginatedMenu {

    private final NexusDuels plugin;
    private final MenuTemplate template;
    private final List<DuelStore.Rating> rows;

    public LadderMenu(NexusDuels plugin, List<DuelStore.Rating> rows, Menu parent) {
        this(plugin, rows, MenuTemplate.from(plugin.menus().getSection("ladder")));
        if (parent != null) {
            parent(parent);
        }
    }

    private LadderMenu(NexusDuels plugin, List<DuelStore.Rating> rows, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.rows = rows;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        int place = 1;
        for (DuelStore.Rating r : rows) {
            Placeholders ph = Placeholders.of("place", place++, "player", r.name(), "rating", r.rating()).add("wins", r.wins()).add("losses", r.losses()).add("streak", r.streak());
            out.add(MenuItem.display(template.item("entry-item", ph)));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
