package dev.nexus.holograms.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.holograms.Hologram;
import dev.nexus.holograms.NexusHolograms;
import dev.nexus.holograms.command.HologramCommands;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Every hologram, nearest first for the viewer. Click to edit, shift-click to teleport. */
public final class HologramListMenu extends PaginatedMenu {

    private final NexusHolograms plugin;
    private final MenuTemplate template;

    public HologramListMenu(NexusHolograms plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private HologramListMenu(NexusHolograms plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusholograms.admin");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Player viewer = viewer();
        List<Hologram> all = new ArrayList<>(plugin.holograms().all());
        if (viewer != null) {
            all.sort(Comparator.comparingDouble((Hologram h) -> distance(viewer, h)).thenComparing(Hologram::name));
        } else {
            all.sort(Comparator.comparing(Hologram::name));
        }
        List<MenuItem> out = new ArrayList<>();
        for (Hologram h : all) {
            Placeholders ph = HologramCommands.info(h);
            var item = ItemBuilder.of(h.enabled() ? Material.NAME_TAG : Material.BARRIER)
                    .name(template.text("entry-item.name", "<white><name>"), ph)
                    .lore(template.lines("entry-item.lore"), ph).build();
            out.add(MenuItem.of(item, MenuItem.clicksIf(h.location().isWorldLoaded(), c -> {
                if (c.isShift() && h.location().isWorldLoaded()) {
                    c.player().closeInventory();
                    c.player().teleportAsync(h.location().toLocation());
                } else {
                    new HologramEditorMenu(plugin, h.name()).parent(this).open(c.player());
                }
            }, ClickType.SHIFT_LEFT)));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    private static double distance(Player p, Hologram h) {
        var l = h.location().toLocation();
        return l.getWorld() != null && l.getWorld().equals(p.getWorld()) ? l.distanceSquared(p.getLocation()) : Double.MAX_VALUE;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
