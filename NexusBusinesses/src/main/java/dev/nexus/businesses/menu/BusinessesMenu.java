package dev.nexus.businesses.menu;

import dev.nexus.businesses.Business;
import dev.nexus.businesses.NexusBusinesses;
import dev.nexus.businesses.command.BusinessCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** All businesses. Click one that is hiring (or has invited you) to join. Players without a business also get a found-one button. */
public final class BusinessesMenu extends PaginatedMenu {

    private final NexusBusinesses plugin;
    private final MenuTemplate template;

    public BusinessesMenu(NexusBusinesses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("businesses")));
    }

    private BusinessesMenu(NexusBusinesses plugin, MenuTemplate template) {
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
        for (Business b : plugin.service().all()) {
            Placeholders ph = Placeholders.create().add("business", b.name()).add("owner", b.ownerName()).add("employees", String.valueOf(b.employees().size()))
                    .add("hiring", b.hiring() ? "open to applicants" : "by invite only");
            var item = ItemBuilder.of(b.hiring() ? Material.EMERALD : Material.GOLD_INGOT).name(template.text("entry-item.name", "<white><business>"), ph)
                    .lore(template.lines("entry-item.lore"), ph).build();
            out.add(MenuItem.of(item, click -> {
                Player p = click.player();
                if (plugin.service().of(p.getUniqueId()) != null) {
                    return;
                }
                BusinessCommands.report(plugin, p, plugin.service().join(p, b.name()));
                p.closeInventory();
            }));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        Player viewer = viewer();
        boolean free = viewer != null && plugin.service().of(viewer.getUniqueId()) == null;
        Map<String, java.util.function.Consumer<dev.nexus.menus.MenuClick>> actions = new HashMap<>();
        if (free) {
            actions.put("found", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.name", this, text -> {
                BusinessCommands.report(plugin, c.player(), plugin.service().create(c.player(), text.trim()));
                return true;
            }));
        }
        template.apply(this, Placeholders.of("cost", dev.nexus.businesses.Amounts.format(plugin.service().settings().createCostCents())), actions);
    }
}
