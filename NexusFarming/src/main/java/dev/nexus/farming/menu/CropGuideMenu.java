package dev.nexus.farming.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.farming.CropDef;
import dev.nexus.farming.NexusFarming;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every crop with its growth time, seasons and yield. Clicking a crop gives nothing; the guide is read only. */
public final class CropGuideMenu extends PaginatedMenu {

    private final NexusFarming plugin;
    private final MenuTemplate template;

    public CropGuideMenu(NexusFarming plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("guide")));
    }

    private CropGuideMenu(NexusFarming plugin, MenuTemplate template) {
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
        String world = viewer == null ? plugin.getServer().getWorlds().get(0).getName() : viewer.getWorld().getName();
        String season = plugin.service().seasons().season(world);
        for (CropDef d : plugin.service().crops().values()) {
            boolean now = d.inSeason(season);
            Placeholders ph = Placeholders.create().add("name", d.name()).add("minutes", d.growthMinutes()).add("min", d.minYield()).add("max", d.maxYield())
                    .add("seasons", d.seasons().isEmpty() ? "every season" : String.join(", ", d.seasons())).add("light", d.minLight())
                    .parsed("now", now ? "<#5CE1A0>In season now" : "<#FF6B6B>Out of season, grows slowly");
            out.add(MenuItem.display(ItemBuilder.retype(template.item("crop-item", ph), d.produce())));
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
