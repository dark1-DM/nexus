package dev.nexus.crates.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Crate;
import dev.nexus.crates.NexusCrates;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** All crates with the viewer's keys. Left-click opens (when allowed away from the block), right-click previews. */
public final class CratesMenu extends PaginatedMenu {

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public CratesMenu(NexusCrates plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("crates")), viewer);
    }

    private CratesMenu(NexusCrates plugin, MenuTemplate template, Player viewer) {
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
        boolean openHere = plugin.settingsFile().getBoolean("opening.allow-from-menu", true);
        List<MenuItem> out = new ArrayList<>();
        for (Crate crate : plugin.catalog().all()) {
            if (!crate.permission().isEmpty() && !plugin.nexus().permissions().has(viewer, crate.permission())
                    && !template.section().getBoolean("show-locked", true)) {
                continue;
            }
            int virtual = plugin.crates().virtualKeys(viewer.getUniqueId(), crate.id());
            int physical = plugin.crates().physicalKeys(viewer, crate);
            Placeholders ph = plugin.crates().placeholders(crate).add("virtual_keys", virtual)
                    .add("physical_keys", physical).add("keys", virtual + physical).add("rewards", crate.rewards().size());
            ItemBuilder b = ItemBuilder.from(crate.icon()).name(crate.displayName())
                    .addLore(template.section().getStringList("crate-lore"), ph)
                    .addLore(template.section().getStringList(openHere ? "hint-open" : "hint-preview"), ph)
                    .glow(virtual + physical > 0);
            out.add(MenuItem.of(b.build(), MenuItem.clicksIf(openHere && crate.preview(), click -> {
                if (click.isRight() || !openHere) {
                    if (crate.preview()) {
                        new PreviewMenu(plugin, crate, click.player()).parent(this).open(click.player());
                    }
                    return;
                }
                click.player().closeInventory();
                plugin.openFromMenu(click.player(), crate);
            }, ClickType.RIGHT)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("player", viewer.getName()), Map.of());
    }
}
