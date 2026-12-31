package dev.nexus.vaults;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The player's vault pages, and the button to buy one. */
final class PagesMenu extends PaginatedMenu {

    private final NexusVaults plugin;
    private final MenuTemplate template;
    private final int allowed;

    PagesMenu(NexusVaults plugin, int allowed) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("pages")), allowed);
    }

    private PagesMenu(NexusVaults plugin, MenuTemplate template, int allowed) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.allowed = allowed;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (int i = 1; i <= allowed; i++) {
            int page = i;
            Placeholders ph = Placeholders.of("number", String.valueOf(i));
            out.add(MenuItem.of(ItemBuilder.of(Material.CHEST).name(template.text("entry-item.name", "<white>Vault <number>"), ph)
                    .lore(template.lines("entry-item.lore"), ph).build(), click -> plugin.openOwn(click.player(), page)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("price", plugin.price()), Map.of("buy", click -> plugin.buy(click.player())));
    }
}
