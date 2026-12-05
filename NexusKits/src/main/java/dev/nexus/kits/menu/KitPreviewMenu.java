package dev.nexus.kits.menu;

import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.kits.Kit;
import dev.nexus.kits.KitResult;
import dev.nexus.kits.NexusKits;
import dev.nexus.kits.command.KitCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.kits.KitService;

import java.util.ArrayList;
import java.util.Locale;
import java.util.List;
import java.util.Map;

/** Read-only view of a kit's items with a claim button. Items can't be taken out. */
public final class KitPreviewMenu extends PaginatedMenu {

    private final NexusKits plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final Kit kit;

    public KitPreviewMenu(NexusKits plugin, Player viewer, Kit kit) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("preview")), viewer, kit);
    }

    private KitPreviewMenu(NexusKits plugin, MenuTemplate template, Player viewer, Kit kit) {
        super(plugin, template.title(plugin.kits().placeholders(kit)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.kit = kit;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (ItemStack item : kit.rewards().itemCopies()) {
            out.add(MenuItem.display(item));
        }
        Placeholders ph = plugin.kits().placeholders(kit);
        if (kit.rewards().money() > 0) {
            out.add(MenuItem.display(template.item("money-item", ph.add("money",
                    plugin.nexus().economy().format(kit.rewards().money())))));
        }
        if (kit.rewards().xpLevels() > 0 || kit.rewards().xpPoints() > 0) {
            out.add(MenuItem.display(template.item("xp-item", ph.add("levels", kit.rewards().xpLevels())
                    .add("points", kit.rewards().xpPoints()))));
        }
        if (!kit.rewards().commands().isEmpty() || !kit.rewards().playerCommands().isEmpty()) {
            out.add(MenuItem.display(template.item("commands-item", ph)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, plugin.kits().placeholders(kit), Map.of("claim", click -> {
            KitResult r = KitCommands.claim(plugin, click.player(), kit);
            if (r == KitResult.CLAIMED && plugin.settingsFile().getBoolean("menu.close-after-claim", true)) {
                click.player().closeInventory();
            } else {
                refresh();
            }
        }));
        KitService.Status status = plugin.kits().status(viewer, kit);
        for (int slot : template.slots('i')) {
            set(slot, KitsMenu.item(plugin, template, viewer, kit, status));
        }
        if (status != KitService.Status.AVAILABLE) {
            // The claim button shows why the kit can't be claimed right now instead of failing on click.
            Placeholders ph = plugin.kits().placeholders(kit)
                    .add("remaining", plugin.nexus().time().formatMillis(plugin.kits().remaining(viewer, kit)));
            ItemStack blocked = template.item("claim-blocked", ph);
            ItemBuilder b = ItemBuilder.from(blocked);
            b.addLore(template.section().getStringList("status." + status.name().toLowerCase(Locale.ROOT)), ph);
            for (int slot : template.slots('K')) {
                set(slot, MenuItem.display(b.build()));
            }
        }
    }
}
