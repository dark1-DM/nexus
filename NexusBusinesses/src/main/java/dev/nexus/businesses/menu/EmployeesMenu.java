package dev.nexus.businesses.menu;

import dev.nexus.businesses.Amounts;
import dev.nexus.businesses.Business;
import dev.nexus.businesses.NexusBusinesses;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** The owner first, then employees. The owner clicks an employee for salary and firing. */
public final class EmployeesMenu extends PaginatedMenu {

    private final NexusBusinesses plugin;
    private final MenuTemplate template;

    public EmployeesMenu(NexusBusinesses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("employees")));
    }

    private EmployeesMenu(NexusBusinesses plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    private ItemStackHolder head(java.util.UUID id, String section, Placeholders ph) {
        var item = ItemBuilder.of(Material.PLAYER_HEAD).name(template.text(section + ".name", "<white><player>"), ph).lore(template.lines(section + ".lore"), ph).build();
        if (item.getItemMeta() instanceof SkullMeta meta) {
            meta.setOwningPlayer(plugin.getServer().getOfflinePlayer(id));
            item.setItemMeta(meta);
        }
        return new ItemStackHolder(item);
    }

    private record ItemStackHolder(org.bukkit.inventory.ItemStack item) {
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        Business b = viewer == null ? null : plugin.service().of(viewer.getUniqueId());
        if (b == null) {
            return out;
        }
        boolean owner = b.owner().equals(viewer.getUniqueId());
        out.add(MenuItem.display(head(b.owner(), "owner-item", Placeholders.of("player", b.ownerName())).item()));
        List<Business.Employee> list = new ArrayList<>(b.employees().values());
        list.sort(Comparator.comparing(Business.Employee::name, String.CASE_INSENSITIVE_ORDER));
        for (Business.Employee e : list) {
            Placeholders ph = Placeholders.create().add("player", e.name()).add("salary", e.salaryCents() > 0 ? Amounts.format(e.salaryCents()) : "none");
            var item = head(e.id(), owner ? "employee-item-owner" : "employee-item", ph).item();
            out.add(owner ? MenuItem.of(item, click -> new EmployeeMenu(plugin, e.id()).parent(this).open(click.player())) : MenuItem.display(item));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
