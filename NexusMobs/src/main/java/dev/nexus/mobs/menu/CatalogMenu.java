package dev.nexus.mobs.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.mobs.MobDefinition;
import dev.nexus.mobs.MobService;
import dev.nexus.mobs.NexusMobs;
import dev.nexus.mobs.TrackedMob;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Every defined mob. With nexusmobs.spawn a click spawns one where you stand. */
public final class CatalogMenu extends PaginatedMenu {

    private final NexusMobs plugin;
    private final MenuTemplate template;

    public CatalogMenu(NexusMobs plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("catalog")));
    }

    private CatalogMenu(NexusMobs plugin, MenuTemplate template) {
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
        for (MobDefinition d : plugin.mobs().definitions().values()) {
            Placeholders ph = Placeholders.create().add("display", dev.nexus.core.message.TextFormatter.plain(dev.nexus.core.message.TextFormatter.parse(d.display()))).add("type", d.type().name())
                    .add("health", d.health() == null ? "default" : String.format(Locale.ROOT, "%.0f", d.health()))
                    .add("damage", d.damage() == null ? "default" : String.format(Locale.ROOT, "%.0f", d.damage()))
                    .add("alive", plugin.mobs().alive(d.id()))
                    .add("action", "Click to spawn one here");
            out.add(MenuItem.of(template.item("mob-item", ph), click -> {
                Player p = click.player();
                if (!p.hasPermission("nexusmobs.spawn")) {
                    return;
                }
                MobService.SpawnResult r = plugin.mobs().spawn(d, p.getLocation(), TrackedMob.Source.COMMAND, null);
                plugin.messages().send(p, r.ok() ? "info.spawned" : "error." + r.status().name().toLowerCase(Locale.ROOT).replace('_', '-'),
                        Placeholders.of("id", d.id(), "count", 1));
                if (r.ok()) {
                    plugin.nexus().audit().record(p, plugin, "mobs.spawn", d.id(), "menu");
                }
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
