package dev.nexus.notifications.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.notifications.NexusNotifications;
import dev.nexus.notifications.NotificationCategory;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One button per category the viewer may receive, plus do-not-disturb. */
public final class SettingsMenu extends PaginatedMenu {

    private final NexusNotifications plugin;
    private final MenuTemplate template;

    public SettingsMenu(NexusNotifications plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("settings")));
    }

    private SettingsMenu(NexusNotifications plugin, MenuTemplate template) {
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
        if (viewer == null) {
            return out;
        }
        for (NotificationCategory cat : plugin.service().categories()) {
            if (cat.permission() != null && !viewer.hasPermission(cat.permission())) {
                continue;
            }
            boolean on = plugin.service().enabled(viewer.getUniqueId(), cat);
            Placeholders ph = Placeholders.create().add("category", cat.label())
                    .add("state", on ? "ON" : "OFF").add("forced", cat.forced() ? "Always on" : "Click to switch");
            out.add(MenuItem.of(template.item(on ? "category-on" : "category-off", ph), click -> {
                if (cat.forced()) {
                    return;
                }
                plugin.service().setEnabled(click.player().getUniqueId(), cat, !on);
                refresh();
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("dnd", viewer() != null && plugin.service().dndSwitch(viewer().getUniqueId()) ? "ON" : "OFF"), Map.of(
                "dnd", click -> {
                    boolean now = plugin.service().dndSwitch(click.player().getUniqueId());
                    plugin.service().setDnd(click.player().getUniqueId(), !now);
                    refresh();
                },
                "inbox", click -> new InboxMenu(plugin).open(click.player())));
    }
}
