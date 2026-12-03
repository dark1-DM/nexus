package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.audit.AuditEntry;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The admin log, newest first. {@code filter} is a player name (actor or target) or, with {@code actionPrefix}, the
 * start of an action such as "eco". Loaded asynchronously.
 */
public final class LogMenu extends PaginatedMenu {

    private final NexusAdmin plugin;
    private final MenuTemplate template;
    private volatile List<AuditEntry> entries;

    public LogMenu(NexusAdmin plugin, String filter, boolean actionPrefix) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("menus.log")), filter, actionPrefix);
    }

    private LogMenu(NexusAdmin plugin, MenuTemplate template, String filter, boolean actionPrefix) {
        super(plugin, template.title(Placeholders.of("filter", filter == null || filter.isEmpty() ? "all" : filter)),
                template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        int limit = plugin.settingsFile().getInt("log.entries", 135);
        String byName = actionPrefix || filter == null || filter.isEmpty() ? null : filter;
        plugin.nexus().audit().recent(actionPrefix ? 500 : limit, byName).thenAccept(list -> {
            List<AuditEntry> shown = list;
            if (actionPrefix && filter != null && !filter.isEmpty()) {
                String prefix = filter.toLowerCase(Locale.ROOT);
                shown = list.stream().filter(e -> e.action().toLowerCase(Locale.ROOT).startsWith(prefix))
                        .limit(limit).toList();
            }
            entries = shown;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (viewer() != null) {
                    refresh();
                }
            });
        }).exceptionally(e -> {
            entries = List.of();
            return null;
        });
    }

    public boolean loaded() {
        return entries != null;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<AuditEntry> list = entries;
        if (list == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        for (AuditEntry e : list) {
            Placeholders ph = Placeholders.create().add("action", e.action()).add("actor", e.actorName())
                    .add("plugin", e.plugin()).add("target", e.target() == null || e.target().isEmpty() ? "-" : e.target())
                    .add("details", e.details() == null || e.details().isEmpty() ? "-" : e.details())
                    .add("time", plugin.nexus().time().formatDateTime(e.time()));
            out.add(MenuItem.display(template.item("entry-item", ph)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(entries == null ? "loading-item" : "empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
