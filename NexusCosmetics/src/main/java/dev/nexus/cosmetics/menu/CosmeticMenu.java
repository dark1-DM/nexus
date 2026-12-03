package dev.nexus.cosmetics.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.cosmetics.Cosmetic;
import dev.nexus.cosmetics.CosmeticService;
import dev.nexus.cosmetics.NexusCosmetics;
import dev.nexus.cosmetics.command.CosmeticCommands;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/** One cosmetic: equip or unequip it, preview it, buy it. Buttons that don't apply are left out. */
public final class CosmeticMenu extends Menu {

    private final NexusCosmetics plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final Cosmetic cosmetic;

    public CosmeticMenu(NexusCosmetics plugin, Player viewer, Cosmetic cosmetic) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("cosmetic")), viewer, cosmetic);
    }

    private CosmeticMenu(NexusCosmetics plugin, MenuTemplate template, Player viewer, Cosmetic cosmetic) {
        super(plugin, template.title(Placeholders.create().parsed("cosmetic", plugin.displayName(cosmetic))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.cosmetic = cosmetic;
        template.configure(this);
    }

    @Override
    protected void render() {
        CosmeticService service = plugin.cosmetics();
        Placeholders ph = CategoryMenu.placeholders(plugin, viewer, cosmetic);
        template.apply(this, ph, Map.of());
        for (int slot : template.slots('I')) {
            set(slot, MenuItem.display(CategoryMenu.icon(plugin, template, viewer, cosmetic, "info-item")));
        }
        boolean owned = service.owns(viewer, cosmetic);
        String state = CategoryMenu.state(plugin, viewer, cosmetic);
        for (int slot : template.slots('E')) {
            if (state.equals("equipped")) {
                set(slot, button("unequip", ph), click -> {
                    service.unequip(viewer, cosmetic.type());
                    plugin.messages().send(viewer, "equip.unequipped", ph);
                    plugin.nexus().sounds().play(viewer, "click");
                    refresh();
                });
            } else if (owned) {
                set(slot, button("equip", ph), click -> {
                    CosmeticCommands.equipAndTell(plugin, viewer, cosmetic);
                    refresh();
                });
            } else {
                set(slot, MenuItem.display(button("locked", ph)));
            }
        }
        for (int slot : template.slots('P')) {
            set(slot, button("preview", ph), click -> {
                viewer.closeInventory();
                CosmeticCommands.previewAndTell(plugin, viewer, cosmetic);
            });
        }
        for (int slot : template.slots('$')) {
            if (!owned && cosmetic.buyable()) {
                set(slot, button("buy", ph), click -> CosmeticCommands.buyWithConfirm(plugin, viewer, cosmetic, this));
            }
        }
    }

    private ItemStack button(String name, Placeholders ph) {
        return template.item("buttons." + name, ph);
    }
}
