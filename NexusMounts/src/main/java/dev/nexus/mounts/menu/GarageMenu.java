package dev.nexus.mounts.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.mounts.MountData;
import dev.nexus.mounts.MountKind;
import dev.nexus.mounts.MountService;
import dev.nexus.mounts.NexusMounts;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every mount the player owns. Click to call it or send it home; the upgrade menu is under the right button. */
public final class GarageMenu extends PaginatedMenu {

    private final NexusMounts plugin;
    private final MenuTemplate template;

    public GarageMenu(NexusMounts plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("garage")));
    }

    private GarageMenu(NexusMounts plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    public static Placeholders describe(NexusMounts plugin, MountData m) {
        MountService s = plugin.service();
        MountKind k = s.kind(m.kind);
        int max = s.settings().maxLevel();
        String state = m.downedUntil > System.currentTimeMillis() ? "<#FF6B6B>Recovering"
                : s.outOf(m.owner).filter(o -> o.mount().id == m.id).isPresent() ? "<#5CE1A0>Out" : "<gray>In the garage";
        return Placeholders.create().add("name", m.name).add("kind", k == null ? m.kind : k.name().replaceAll("<[^>]*>", "")).add("speed", m.speed).add("jump", m.jump)
                .add("health", m.health).add("max", max).parsed("state", state);
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        MountService s = plugin.service();
        for (MountData m : s.owned(viewer.getUniqueId())) {
            MountKind k = s.kind(m.kind);
            var stack = ItemBuilder.retype(template.item("mount-item", describe(plugin, m)), k == null ? org.bukkit.Material.SADDLE : k.icon());
            out.add(MenuItem.of(stack, MenuItem.clicks(c -> {
                if (c.type() == org.bukkit.event.inventory.ClickType.RIGHT) {
                    new MountMenu(plugin, m).parent(this).open(c.player());
                    return;
                }
                if (s.outOf(c.player().getUniqueId()).filter(o -> o.mount().id == m.id).isPresent()) {
                    s.dismiss(c.player().getUniqueId());
                } else {
                    MountService.Result r = s.summon(c.player(), m);
                    if (r != MountService.Result.OK) {
                        plugin.messages().send(c.player(), "summon." + r.name().toLowerCase());
                    } else {
                        c.player().closeInventory();
                        return;
                    }
                }
                refresh();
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
        Player viewer = viewer();
        Placeholders ph = Placeholders.create();
        if (viewer != null) {
            ph.add("used", plugin.service().owned(viewer.getUniqueId()).size()).add("limit", plugin.service().garageLimit(viewer));
        }
        template.apply(this, ph, Map.of());
    }
}
