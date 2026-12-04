package dev.nexus.homes.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.homes.Home;
import dev.nexus.homes.NexusHomes;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Homes other players shared with the viewer (Stage 5). A click teleports there. */
public final class SharedHomesMenu extends PaginatedMenu {

    private final NexusHomes plugin;
    private final MenuTemplate template;

    public SharedHomesMenu(NexusHomes plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("shared-homes")));
    }

    private SharedHomesMenu(NexusHomes plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        if (viewer() == null) {
            return out;
        }
        SimpleDateFormat fmt = new SimpleDateFormat(plugin.settingsFile().getString("menu.date-format", "yyyy-MM-dd"), Locale.ROOT);
        for (Home home : plugin.homes().shared(viewer().getUniqueId())) {
            String owner = plugin.getServer().getOfflinePlayer(home.owner()).getName();
            if (!matches(home.name(), owner)) {
                continue;
            }
            Placeholders ph = HomesMenu.placeholders(home, fmt).add("owner", owner == null ? "?" : owner);
            out.add(MenuItem.of(ItemBuilder.retype(template.item("home-item", ph), home.icon()), click -> {
                click.player().closeInventory();
                plugin.homes().teleport(click.player(), home);
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
