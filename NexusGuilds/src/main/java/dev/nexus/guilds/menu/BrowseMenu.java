package dev.nexus.guilds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Open guilds anybody may join. */
public final class BrowseMenu extends PaginatedMenu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;

    public BrowseMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("browse")));
    }

    private BrowseMenu(NexusGuilds plugin, MenuTemplate template) {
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
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Guild g : plugin.guilds().top(dev.nexus.guilds.GuildService.TopOrder.MEMBERS)) {
            if (!g.open() || !matches(g.name(), g.tag())) {
                continue;
            }
            Placeholders ph = TopMenu.placeholders(plugin, g);
            out.add(MenuItem.of(template.item("guild-item", ph), click -> {
                Player p = click.player();
                if (GuildMenus.report(plugin, p, plugin.guilds().joinOpen(p, g.name()))) {
                    p.closeInventory();
                    GuildMenus.openMain(plugin, p);
                } else {
                    refresh();
                }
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
