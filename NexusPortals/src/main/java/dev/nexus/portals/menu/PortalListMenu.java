package dev.nexus.portals.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.portals.NexusPortals;
import dev.nexus.portals.Portal;
import dev.nexus.portals.command.PortalCommands;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Every portal. Click to edit, shift-click to teleport next to it. */
public final class PortalListMenu extends PaginatedMenu {

    private final NexusPortals plugin;
    private final MenuTemplate template;

    public PortalListMenu(NexusPortals plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private PortalListMenu(NexusPortals plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusportals.admin");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<Portal> all = new ArrayList<>(plugin.portals().all());
        all.sort(Comparator.comparing(Portal::name, String.CASE_INSENSITIVE_ORDER));
        for (Portal p : all) {
            Placeholders ph = PortalCommands.info(p);
            var item = ItemBuilder.of(p.enabled() ? Material.ENDER_EYE : Material.ENDER_PEARL)
                    .name(template.text("entry-item.name", "<white><name>"), ph).lore(template.lines("entry-item.lore"), ph).build();
            out.add(MenuItem.of(item, MenuItem.clicks(c -> {
                if (c.isShift()) {
                    var w = plugin.getServer().getWorld(p.world());
                    if (w != null) {
                        c.player().closeInventory();
                        c.player().teleportAsync(plugin.portals().boxCenter(p).toLocation());
                    }
                } else {
                    new PortalEditorMenu(plugin, p.name()).parent(this).open(c.player());
                }
            }, ClickType.SHIFT_LEFT)));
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
