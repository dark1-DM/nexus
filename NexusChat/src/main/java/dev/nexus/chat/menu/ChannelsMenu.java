package dev.nexus.chat.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.chat.ChatChannel;
import dev.nexus.chat.NexusChat;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pick the channel you talk in; right click hides or shows a channel. */
public final class ChannelsMenu extends PaginatedMenu {

    private final NexusChat plugin;
    private final MenuTemplate template;
    private Player viewer;

    public ChannelsMenu(NexusChat plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("channels")));
    }

    private ChannelsMenu(NexusChat plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        this.viewer = player;
        refresh();
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        if (viewer == null) {
            return out;
        }
        var service = plugin.service();
        ChatChannel active = service.active(viewer);
        for (ChatChannel c : service.channels()) {
            if (!service.canUse(viewer, c)) {
                continue;
            }
            String state = c.id().equals(active.id()) ? "talking here" : service.isHidden(viewer, c.id()) ? "hidden" : "listening";
            Placeholders ph = Placeholders.create().add("channel", c.label()).add("state", state)
                    .add("range", c.radius() > 0 ? (int) c.radius() + " blocks" : "everywhere");
            out.add(MenuItem.of(template.item(c.id().equals(active.id()) ? "active-item" : "entry-item", ph), MenuItem.clicks(click -> {
                if (click.isRight()) {
                    service.toggleHidden(click.player(), c.id());
                } else {
                    service.setActive(click.player(), c.id());
                }
                refresh();
            }, ClickType.RIGHT)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
