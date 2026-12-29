package dev.nexus.graves.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.graves.Grave;
import dev.nexus.graves.GraveService;
import dev.nexus.graves.NexusGraves;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The graves of one player. Click opens one (when close enough), right click points the compass at it. */
public final class GraveListMenu extends PaginatedMenu {

    private final NexusGraves plugin;
    private final MenuTemplate template;
    private final UUID owner;

    public GraveListMenu(NexusGraves plugin, UUID owner) {
        this(plugin, owner, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private GraveListMenu(NexusGraves plugin, UUID owner, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.owner = owner;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        GraveService service = plugin.service();
        List<MenuItem> out = new ArrayList<>();
        for (Grave g : service.of(owner)) {
            boolean open = service.now() >= g.ownerUntil();
            Placeholders ph = Placeholders.of("ref", g.ref(), "world", g.worldName(), "coords", g.x() + " " + g.y() + " " + g.z())
                    .add("left", plugin.nexus().time().formatMillis(Math.max(0, g.expiresAt() - service.now())))
                    .add("state", plugin.messages().text(open ? "state.public" : "state.owner", open ? "open to everyone" : "owner only", null))
                    .add("stacks", g.items().size());
            out.add(MenuItem.of(template.item("grave-item", ph), MenuItem.clicks(click -> {
                Player p = click.player();
                if (click.isRight()) {
                    track(p, g);
                    return;
                }
                Location at = g.location(plugin.getServer().getWorld(g.worldName()));
                boolean near = at.getWorld() != null && p.getWorld().equals(at.getWorld()) && p.getLocation().distance(at) <= service.settings().openDistance();
                if (!near && !p.hasPermission("nexusgraves.admin.others")) {
                    plugin.messages().send(p, "error.too-far", Placeholders.of("distance", (int) service.settings().openDistance()));
                    track(p, g);
                    return;
                }
                new GraveMenu(plugin, g, this).open(p);
            }, ClickType.RIGHT)));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    private void track(Player p, Grave g) {
        var w = plugin.getServer().getWorld(g.worldName());
        if (w == null || !w.equals(p.getWorld())) {
            plugin.messages().send(p, "track.other-world", Placeholders.of("world", g.worldName()));
            return;
        }
        Location at = g.location(w);
        p.setCompassTarget(at);
        plugin.messages().send(p, "track.ok", Placeholders.of("coords", g.x() + " " + g.y() + " " + g.z(), "distance", (int) p.getLocation().distance(at)));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("count", plugin.service().count(owner)), java.util.Map.of());
    }
}
