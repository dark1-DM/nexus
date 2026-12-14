package dev.nexus.graves.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.graves.Grave;
import dev.nexus.graves.GraveService;
import dev.nexus.graves.NexusGraves;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** What a grave holds. The items are shown as they are; "Take everything" moves what fits into the inventory. */
public final class GraveMenu extends PaginatedMenu {

    private final NexusGraves plugin;
    private final MenuTemplate template;
    private final Grave grave;

    public GraveMenu(NexusGraves plugin, Grave grave, Menu parent) {
        this(plugin, grave, parent, MenuTemplate.from(plugin.menus().getSection("grave")));
    }

    private GraveMenu(NexusGraves plugin, Grave grave, Menu parent, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("player", grave.ownerName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.grave = grave;
        if (parent != null) {
            parent(parent);
        }
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (ItemStack i : grave.items()) {
            out.add(MenuItem.display(i.clone()));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        GraveService service = plugin.service();
        Placeholders ph = Placeholders.of("player", grave.ownerName(), "xp", grave.xp(), "stacks", grave.items().size())
                .add("time", plugin.nexus().time().formatMillis(Math.max(0, grave.expiresAt() - service.now())))
                .add("coords", grave.x() + " " + grave.y() + " " + grave.z());
        template.apply(this, ph, Map.of("take", click -> {
            Player p = click.player();
            if (service.access(p, grave) == GraveService.Access.DENIED) {
                plugin.messages().send(p, "error.not-yours", Placeholders.of("player", grave.ownerName()));
                return;
            }
            if (!service.byRef(grave.ref()).isPresent()) {
                p.closeInventory();
                return;
            }
            GraveService.TakeResult r = service.take(p, grave);
            plugin.messages().send(p, "take." + r.name().toLowerCase().replace('_', '-'));
            plugin.nexus().sounds().play(p, r == GraveService.TakeResult.NOTHING_FIT ? "error" : "success");
            if (r == GraveService.TakeResult.OK || r == GraveService.TakeResult.GONE) {
                p.closeInventory();
            } else {
                setPage(0);
                refresh();
            }
        }));
    }
}
