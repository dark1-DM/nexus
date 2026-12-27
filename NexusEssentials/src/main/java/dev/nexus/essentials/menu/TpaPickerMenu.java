package dev.nexus.essentials.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.essentials.NexusEssentials;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pick an online player to send a teleport request to. Works as a form for Bedrock players. */
public final class TpaPickerMenu extends PaginatedMenu {

    private final NexusEssentials plugin;
    private final MenuTemplate template;
    private final boolean here;

    public TpaPickerMenu(NexusEssentials plugin, boolean here) {
        this(plugin, here, MenuTemplate.from(plugin.menus().getSection("tpa-picker")));
    }

    private TpaPickerMenu(NexusEssentials plugin, boolean here, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.here = here;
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
        if (viewer == null) {
            return out;
        }
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other.equals(viewer) || !viewer.canSee(other)) {
                continue;
            }
            out.add(MenuItem.of(template.item("player-item", Placeholders.of("player", other.getName())), click -> {
                click.player().closeInventory();
                if (other.isOnline()) {
                    plugin.tpa().request(click.player(), other, here);
                } else {
                    plugin.messages().send(click.player(), "tpa.gone", Placeholders.of("player", other.getName()));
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
