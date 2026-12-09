package dev.nexus.guilds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** All members of the viewer's guild; a click opens the member's options. */
public final class MembersMenu extends PaginatedMenu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;

    public MembersMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("members")));
    }

    private MembersMenu(NexusGuilds plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    private Optional<Guild> guild() {
        Player viewer = viewer();
        return viewer == null ? Optional.empty() : plugin.guilds().guildOf(viewer.getUniqueId());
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
        Optional<Guild> guild = guild();
        if (guild.isEmpty()) {
            return out;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        for (Guild.Member m : guild.get().members()) {
            if (!matches(m.name(), m.rank().id())) {
                continue;
            }
            Placeholders ph = Placeholders.create().add("player", m.name()).add("rank", m.rank().id())
                    .add("status", plugin.getServer().getPlayer(m.id()) != null ? "Online" : "Offline")
                    .add("joined", fmt.format(new Date(m.joinedAt())))
                    .add("contributed", plugin.guilds().formatMoney(m.contributed()));
            out.add(MenuItem.of(GuildMenus.head(template.item("member-item", ph), m.id()),
                    click -> new MemberMenu(plugin, m.id(), m.name()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        if (guild().isEmpty() && viewer() != null) {
            plugin.getServer().getScheduler().runTask(plugin, () -> viewer().closeInventory());
            return;
        }
        template.apply(this, Placeholders.create(), Map.of());
    }
}
