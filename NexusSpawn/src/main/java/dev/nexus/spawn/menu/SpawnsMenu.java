package dev.nexus.spawn.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.spawn.NexusSpawn;
import dev.nexus.spawn.Spawn;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The spawns a player may use; click one to go there. Admins also see restricted ones. */
public final class SpawnsMenu extends PaginatedMenu {

    private final NexusSpawn plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public SpawnsMenu(NexusSpawn plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("spawns")), viewer);
    }

    private SpawnsMenu(NexusSpawn plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Spawn best = plugin.spawns().chosen(viewer);
        boolean admin = plugin.nexus().permissions().has(viewer, "nexusspawn.admin.set");
        for (Spawn s : plugin.spawns().all()) {
            boolean usable = plugin.spawns().canUse(viewer, s);
            if (!usable && !admin) {
                continue;
            }
            Placeholders ph = plugin.spawns().placeholders(s);
            String path = !s.location().isWorldLoaded() ? "spawn-item.unavailable" : usable ? "spawn-item.usable" : "spawn-item.locked";
            ItemBuilder b = ItemBuilder.from(template.item(path, ph)).glow(best != null && best.name().equals(s.name()));
            out.add(MenuItem.of(b.build(), click -> {
                if (usable && s.location().isWorldLoaded()) {
                    click.player().closeInventory();
                    plugin.spawns().teleport(click.player(), s, true);
                }
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("player", viewer.getName()), Map.of());
    }
}
