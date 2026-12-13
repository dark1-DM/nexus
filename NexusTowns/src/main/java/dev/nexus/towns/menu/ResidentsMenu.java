package dev.nexus.towns.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.towns.NexusTowns;
import dev.nexus.towns.Town;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Everyone in the town, mayor first. Staff click a resident for the role and removal buttons. */
public final class ResidentsMenu extends PaginatedMenu {

    private final NexusTowns plugin;
    private final MenuTemplate template;

    public ResidentsMenu(NexusTowns plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("residents")));
    }

    private ResidentsMenu(NexusTowns plugin, MenuTemplate template) {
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
        Player viewer = viewer();
        Town t = viewer == null ? null : plugin.service().town(viewer.getUniqueId());
        if (t == null) {
            return out;
        }
        Town.Role mine = t.roleOf(viewer.getUniqueId());
        List<Town.Resident> list = new ArrayList<>(t.residents().values());
        list.sort(Comparator.comparing((Town.Resident r) -> r.role().ordinal()).reversed().thenComparing(Town.Resident::name, String.CASE_INSENSITIVE_ORDER));
        for (Town.Resident r : list) {
            Placeholders ph = Placeholders.create().add("player", r.name()).add("role", r.role().name().toLowerCase());
            var item = ItemBuilder.of(Material.PLAYER_HEAD).name(template.text("entry-item.name", "<white><player>"), ph)
                    .lore(template.lines(mine.atLeast(Town.Role.ASSISTANT) && r.role().ordinal() < mine.ordinal() ? "entry-item.lore-manage" : "entry-item.lore"), ph).build();
            if (item.getItemMeta() instanceof SkullMeta meta) {
                meta.setOwningPlayer(plugin.getServer().getOfflinePlayer(r.id()));
                item.setItemMeta(meta);
            }
            boolean manage = mine.atLeast(Town.Role.ASSISTANT) && r.role().ordinal() < mine.ordinal();
            out.add(manage ? MenuItem.of(item, click -> new ResidentMenu(plugin, r.id()).parent(this).open(click.player())) : MenuItem.display(item));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
