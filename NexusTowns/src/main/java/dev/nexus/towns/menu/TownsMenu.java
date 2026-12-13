package dev.nexus.towns.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.towns.Amounts;
import dev.nexus.towns.NexusTowns;
import dev.nexus.towns.Result;
import dev.nexus.towns.Town;
import dev.nexus.towns.command.TownCommands;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** All towns, biggest first. Click one to join it (open towns, or with an invite). Players with no town also get a found-a-town button. */
public final class TownsMenu extends PaginatedMenu {

    private final NexusTowns plugin;
    private final MenuTemplate template;

    public TownsMenu(NexusTowns plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("towns")));
    }

    private TownsMenu(NexusTowns plugin, MenuTemplate template) {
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
        for (Town t : plugin.service().all()) {
            Placeholders ph = Placeholders.create().add("town", t.name()).add("mayor", t.residents().get(t.mayor()).name())
                    .add("residents", String.valueOf(t.residents().size())).add("chunks", String.valueOf(plugin.service().chunkCount(t)))
                    .add("state", t.open() ? "open to everyone" : "invite only");
            var item = ItemBuilder.of(t.open() ? Material.OAK_DOOR : Material.IRON_DOOR).name(template.text("entry-item.name", "<white><town>"), ph)
                    .lore(template.lines("entry-item.lore"), ph).build();
            out.add(MenuItem.of(item, click -> {
                if (plugin.service().town(click.player().getUniqueId()) != null) {
                    return;
                }
                TownCommands.report(plugin, click.player(), plugin.service().join(click.player(), t.name()));
                click.player().closeInventory();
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
        boolean free = viewer != null && plugin.service().town(viewer.getUniqueId()) == null;
        Map<String, java.util.function.Consumer<dev.nexus.menus.MenuClick>> actions = new java.util.HashMap<>();
        if (free) {
            actions.put("found", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.name", this, text -> {
                TownCommands.report(plugin, c.player(), plugin.service().create(c.player(), text.trim()));
                return true;
            }));
        }
        template.apply(this, Placeholders.of("cost", Amounts.format(plugin.service().settings().createCostCents())), actions);
    }
}
