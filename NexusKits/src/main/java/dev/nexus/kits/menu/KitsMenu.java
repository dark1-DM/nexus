package dev.nexus.kits.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.kits.Kit;
import dev.nexus.kits.KitService;
import dev.nexus.kits.NexusKits;
import dev.nexus.kits.command.KitCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * All kits the player can see, with their status. A click opens the preview (which has a claim button); with
 * {@code menu.click-action: claim}, a click claims and right/shift-click previews (Bedrock always previews).
 */
public final class KitsMenu extends PaginatedMenu {

    private final NexusKits plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public KitsMenu(NexusKits plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("kits")), viewer);
    }

    private KitsMenu(NexusKits plugin, MenuTemplate template, Player viewer) {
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
        boolean showLocked = plugin.settingsFile().getBoolean("menu.show-locked-kits", true);
        List<MenuItem> out = new ArrayList<>();
        for (Kit kit : plugin.catalog().all()) {
            KitService.Status status = plugin.kits().status(viewer, kit);
            if (status == KitService.Status.LOCKED && !showLocked) {
                continue;
            }
            out.add(MenuItem.of(item(plugin, template, viewer, kit, status), click -> onClick(click, kit)));
        }
        return out;
    }

    /** The kit's icon with the lore for its status (shared with the preview menu). */
    static ItemStack item(NexusKits plugin, MenuTemplate template, Player viewer, Kit kit, KitService.Status status) {
        Placeholders ph = plugin.kits().placeholders(kit)
                .add("remaining", plugin.nexus().time().formatMillis(plugin.kits().remaining(viewer, kit)));
        ItemStack base = template.item("kit-item", ph);
        ItemBuilder b = ItemBuilder.from(ItemBuilder.retype(base, kit.icon()));
        b.addLore(kit.description(), ph);
        b.addLore(template.section().getStringList("status." + status.name().toLowerCase(Locale.ROOT)), ph);
        if (kit.cost() > 0) {
            b.addLore(template.section().getStringList("cost-lore"), ph);
        }
        b.glow(status == KitService.Status.AVAILABLE && template.section().getBoolean("glow-available", true));
        return b.build();
    }

    private void onClick(MenuClick click, Kit kit) {
        Player p = click.player();
        String mode = plugin.settingsFile().getString("menu.click-action", "preview");
        boolean bedrock = plugin.nexus().integrations().isBedrock(p.getUniqueId());
        boolean shortcut = click.isRight() || click.isShift();
        boolean claim = !bedrock && (mode.equalsIgnoreCase("claim") ? !shortcut : shortcut);
        if (claim) {
            KitCommands.claim(plugin, p, kit);
            refresh();
            return;
        }
        new KitPreviewMenu(plugin, p, kit).parent(this).open(p);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        long available = plugin.catalog().all().stream()
                .filter(k -> plugin.kits().status(viewer, k) == KitService.Status.AVAILABLE).count();
        template.apply(this, Placeholders.of("player", viewer.getName(), "available", available), Map.of());
    }
}
