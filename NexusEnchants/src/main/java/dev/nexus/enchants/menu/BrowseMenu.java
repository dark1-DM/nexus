package dev.nexus.enchants.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.enchants.EnchantDef;
import dev.nexus.enchants.EnchantService;
import dev.nexus.enchants.NexusEnchants;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Every enchantment with what it does, where it fits and what it clashes with. Admins can click one to take a book
 * (shift-click for the highest level).
 */
public final class BrowseMenu extends PaginatedMenu {

    private final NexusEnchants plugin;
    private final MenuTemplate template;

    public BrowseMenu(NexusEnchants plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("browse")));
    }

    private BrowseMenu(NexusEnchants plugin, MenuTemplate template) {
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
        EnchantService service = plugin.service();
        for (EnchantDef def : service.catalog().all()) {
            String color = plugin.settingsFile().getString("rarities." + def.rarity() + ".color", "<gray>");
            Placeholders ph = Placeholders.create().parsed("rarity_color", color).parsed("name", def.name()).add("max", def.maxLevel())
                    .add("rarity", def.rarity()).parsed("description", def.description())
                    .add("targets", def.targets().isEmpty() ? "any" : String.join(", ", def.targets()).toLowerCase(Locale.ROOT))
                    .add("conflicts", def.conflicts().isEmpty() ? "none" : String.join(", ", def.conflicts()));
            var stack = ItemBuilder.retype(template.item("entry-item", ph), Material.ENCHANTED_BOOK);
            out.add(MenuItem.of(stack, MenuItem.clicksIf(viewer().hasPermission("nexusenchants.admin.give"), click -> {
                Player p = click.player();
                if (!p.hasPermission("nexusenchants.admin.give")) {
                    return;
                }
                int level = click.isShift() ? def.maxLevel() : 1;
                p.getInventory().addItem(service.book(def, level)).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
                plugin.messages().send(p, "done.given", Placeholders.create().parsed("name", def.name())
                        .add("level", EnchantService.roman(level)).add("player", p.getName()));
            }, ClickType.SHIFT_LEFT)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
