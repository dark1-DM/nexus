package dev.nexus.exploration.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.exploration.ExplorationService;
import dev.nexus.exploration.ExplorationStore;
import dev.nexus.exploration.NexusExploration;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Places the player discovered (structures, points of interest, landmarks) with where they were. A click sets the compass. */
public final class AtlasMenu extends PaginatedMenu {

    private final NexusExploration plugin;
    private final MenuTemplate template;

    public AtlasMenu(NexusExploration plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("atlas")));
    }

    private AtlasMenu(NexusExploration plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    private static boolean isPlace(String key) {
        return key.startsWith("structure:") || key.startsWith("poi:") || key.startsWith("landmark:");
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        ExplorationService service = plugin.service();
        for (ExplorationStore.Found f : service.foundList(viewer.getUniqueId())) {
            if (!isPlace(f.key())) {
                continue;
            }
            String name = service.displayName(f.key());
            if (!matches(name, f.key())) {
                continue;
            }
            Location here = viewer.getLocation();
            String distance = here.getWorld() != null && here.getWorld().getName().equals(f.world())
                    ? (int) Math.hypot(here.getX() - f.x(), here.getZ() - f.z()) + " blocks" : "other world";
            Placeholders ph = Placeholders.create().parsed("name", name).add("category", ExplorationService.pretty(f.key().substring(0, f.key().indexOf(':'))))
                    .add("world", f.world()).add("x", f.x()).add("y", f.y()).add("z", f.z()).add("distance", distance);
            var stack = ItemBuilder.retype(template.item("place-item", ph), f.key().startsWith("structure:") ? Material.STRUCTURE_BLOCK : Material.COMPASS);
            out.add(MenuItem.of(stack, click -> {
                World w = Bukkit.getWorld(f.world());
                if (w == null) {
                    plugin.messages().send(click.player(), "error.no-world");
                    return;
                }
                if (click.player().getWorld().equals(w)) {
                    click.player().setCompassTarget(new Location(w, f.x(), f.y(), f.z()));
                }
                plugin.messages().send(click.player(), "track.set", Placeholders.create().parsed("name", name));
            }));
        }
        return out;
    }

    @Override
    public boolean searchable() {
        return true;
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
