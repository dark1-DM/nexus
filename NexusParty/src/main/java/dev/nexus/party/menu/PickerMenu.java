package dev.nexus.party.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.party.NexusParty;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Online players the leader can invite; one tap sends the invite. */
public final class PickerMenu extends PaginatedMenu {

    private final NexusParty plugin;
    private final MenuTemplate template;

    public PickerMenu(NexusParty plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("picker")));
    }

    private PickerMenu(NexusParty plugin, MenuTemplate template) {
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
        Player viewer = viewer();
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            if (viewer == null || target.equals(viewer) || plugin.parties().partyOf(target.getUniqueId()).isPresent()
                    || !matches(target.getName(), "")) {
                continue;
            }
            out.add(MenuItem.of(PartyMenus.head(template.item("player-item", Placeholders.of("player", target.getName())),
                    target.getUniqueId()), click -> {
                PartyMenus.report(plugin, click.player(), plugin.parties().invite(click.player(), target));
                refresh();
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
