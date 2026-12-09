package dev.nexus.guilds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildService;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Guild ranking by members, bank or level (the sort button cycles). */
public final class TopMenu extends PaginatedMenu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;
    private GuildService.TopOrder order = GuildService.TopOrder.MEMBERS;

    public TopMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("top")));
    }

    private TopMenu(NexusGuilds plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    static Placeholders placeholders(NexusGuilds plugin, Guild g) {
        return Placeholders.create().add("guild", g.name()).add("tag", g.tag()).add("leader", g.leaderName())
                .add("size", g.size()).add("max", plugin.guilds().maxMembers(g)).add("level", g.level())
                .add("bank", plugin.guilds().formatMoney(g.bank()))
                .add("description", g.description().isBlank() ? "-" : g.description());
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        int place = 1;
        for (Guild g : plugin.guilds().top(order)) {
            Placeholders ph = placeholders(plugin, g).add("place", place++);
            out.add(MenuItem.display(template.item("guild-item", ph)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = Map.of("sort", click -> {
            order = GuildService.TopOrder.values()[(order.ordinal() + 1) % GuildService.TopOrder.values().length];
            setPage(0);
            refresh();
        });
        template.apply(this, Placeholders.of("order", order.name().toLowerCase(java.util.Locale.ROOT)), actions);
    }
}
