package dev.nexus.fishing.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.fishing.FishDef;
import dev.nexus.fishing.FishStore;
import dev.nexus.fishing.NexusFishing;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The collection log: every fish with the player's count and best catch; unknown ones are hidden until caught. */
public final class LogMenu extends PaginatedMenu {

    private final NexusFishing plugin;
    private final MenuTemplate template;
    private final Map<String, FishStore.Entry> log;

    public LogMenu(NexusFishing plugin, Map<String, FishStore.Entry> log) {
        this(plugin, log, MenuTemplate.from(plugin.menus().getSection("log")));
    }

    private LogMenu(NexusFishing plugin, Map<String, FishStore.Entry> log, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.log = log;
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
        for (FishDef d : plugin.service().fish().values()) {
            FishStore.Entry e = log.get(d.id());
            if (e == null) {
                out.add(MenuItem.display(template.item("unknown-item", Placeholders.of("rarity", d.rarity().display()))));
                continue;
            }
            Placeholders ph = Placeholders.create().add("name", d.name()).add("count", e.count()).add("size", e.size()).add("weight", e.weight())
                    .parsed("rarity", d.rarity().color() + d.rarity().display()).add("value", d.value());
            out.add(MenuItem.display(ItemBuilder.retype(template.item(d.special() ? "special-item" : "fish-item", ph), d.special() ? Material.CHEST : d.item())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("found", log.size()).add("total", plugin.service().fish().size()), Map.of());
    }
}
