package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Database type, response time and the schema version of every plugin (read asynchronously; the menu fills in when
 * the answer arrives).
 */
public final class DatabaseMenu extends AdminPanel {

    private volatile List<String[]> schemas = List.of();

    public DatabaseMenu(NexusAdmin plugin) {
        super(plugin, "database", null);
        var db = plugin.nexus().database();
        db.selectAsync("SELECT namespace, version FROM " + db.table("schema_versions") + " ORDER BY namespace",
                rs -> new String[]{rs.getString(1), String.valueOf(rs.getInt(2))}).thenAccept(rows -> {
            schemas = rows;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (viewer() != null) {
                    refresh();
                }
            });
        }).exceptionally(e -> null);
    }

    @Override
    protected void render() {
        super.render();
        List<Integer> slots = template.slots('.');
        List<String[]> rows = new ArrayList<>(schemas);
        for (int i = 0; i < slots.size(); i++) {
            if (i < rows.size()) {
                set(slots.get(i), MenuItem.display(template.item("schema-item",
                        Placeholders.of("namespace", rows.get(i)[0], "version", rows.get(i)[1]))));
            } else {
                set(slots.get(i), (MenuItem) null);
            }
        }
    }

    /** For tests: the schema rows shown. */
    public Map<String, String> schemaVersions() {
        Map<String, String> out = new java.util.TreeMap<>();
        for (String[] r : schemas) {
            out.put(r[0], r[1]);
        }
        return out;
    }
}
