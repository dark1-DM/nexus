package dev.nexus.menus.studio;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Earlier saved versions of one menu's customisation. Picking one loads it into the draft, ready to review and save. */
public final class StudioBackupsMenu extends PaginatedMenu {

    /** A backup already read from disk. {@code stamp} is the file name without {@code .yml}. */
    public record Backup(String stamp, MenuCustomization customization) {
    }

    private final NexusMenus plugin;
    private final StudioSession session;
    private final List<Backup> backups;
    private final MenuTemplate template;

    public StudioBackupsMenu(NexusMenus plugin, StudioSession session, List<Backup> backups) {
        this(plugin, session, backups, MenuTemplate.from(plugin.menusConfig().getSection("menus.studio-backups")));
    }

    private StudioBackupsMenu(NexusMenus plugin, StudioSession session, List<Backup> backups, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("menu", session.entry().label())), template.rows());
        this.plugin = plugin;
        this.session = session;
        this.backups = backups;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission("nexus.menus.studio");
        }
    }

    /** {@code 20261219-154633-120} as {@code 2026-12-19 15:46:33} (UTC). */
    static String readable(String stamp) {
        if (stamp.length() < 15) {
            return stamp;
        }
        return stamp.substring(0, 4) + "-" + stamp.substring(4, 6) + "-" + stamp.substring(6, 8) + " "
                + stamp.substring(9, 11) + ":" + stamp.substring(11, 13) + ":" + stamp.substring(13, 15);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Backup backup : backups) {
            MenuCustomization c = backup.customization();
            Placeholders ph = Placeholders.create().add("time", readable(backup.stamp()))
                    .add("title", c.title() == null ? plugin.messages().text("studio.none", "none", viewer()) : c.title())
                    .add("rows", c.rows() == null ? plugin.messages().text("studio.none", "none", viewer()) : c.rows())
                    .add("slots", c.slots().size());
            out.add(MenuItem.of(template.item("backup-item", ph), click -> {
                session.change(c);
                plugin.messages().send(click.player(), "studio.backup-loaded", Placeholders.of("time", readable(backup.stamp())));
                back(click.player());
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
