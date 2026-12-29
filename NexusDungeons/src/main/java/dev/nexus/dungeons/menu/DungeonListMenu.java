package dev.nexus.dungeons.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.dungeons.DungeonDefinition;
import dev.nexus.dungeons.NexusDungeons;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every dungeon with the viewer's keys and whether they may enter now. Left click chooses a difficulty, right click shows the records. */
public final class DungeonListMenu extends PaginatedMenu {

    private final NexusDungeons plugin;
    private final MenuTemplate template;

    public DungeonListMenu(NexusDungeons plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private DungeonListMenu(NexusDungeons plugin, MenuTemplate template) {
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
        for (DungeonDefinition d : plugin.service().definitions().values()) {
            String status = "<#7CE08A>Ready to enter";
            int keys = viewer == null ? 0 : plugin.service().keys(viewer.getUniqueId(), d.id());
            if (viewer != null) {
                var why = plugin.service().lockedReason(viewer, d);
                if (why.isPresent()) {
                    status = why.get().equals("locked") ? "<#FFB84D>No clears left in this period" : "<#FF5C7A>You may not enter";
                } else if (keys < d.keys()) {
                    status = "<#FFB84D>You need a key";
                }
            }
            Placeholders ph = Placeholders.create().parsed("display", d.display()).add("description", d.description()).add("party", d.minParty() + "-" + d.maxParty())
                    .add("keys", keys).add("cost", d.keys()).parsed("status", status);
            out.add(MenuItem.of(ItemBuilder.retype(template.item("dungeon-item", ph), d.icon()), MenuItem.clicks(c -> {
                if (c.isRight()) {
                    var def = d.difficulty(d.defaultDifficulty());
                    RecordsMenu.open(plugin, c.player(), d, def, this);
                } else {
                    DifficultyMenu.open(plugin, c.player(), d, this);
                }
            }, ClickType.RIGHT)));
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
