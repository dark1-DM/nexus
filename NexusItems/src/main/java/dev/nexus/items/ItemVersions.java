package dev.nexus.items;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

/**
 * Item revisions (Stage 5). Each item's definition has a fingerprint ({@link CustomItem#version()}); every time it
 * changes in items.yml (by hand or in the editor), the item's revision goes up by one and the change time is recorded
 * in {@code versions.yml}. Stacks carry their revision, so {@code /nitems version <id>} can tell how far behind a copy
 * is, and stale copies are refreshed when they are held, picked up, joined with, or taken out of a container.
 */
public final class ItemVersions {

    private record Entry(String fingerprint, int revision, long changedAt) {
    }

    private final Plugin plugin;
    private final File file;
    private final Map<String, Entry> entries = new HashMap<>();

    public ItemVersions(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "versions.yml");
        if (file.isFile()) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            var root = yaml.getConfigurationSection("items");
            if (root != null) {
                for (String id : root.getKeys(false)) {
                    entries.put(id, new Entry(root.getString(id + ".fingerprint", ""), Math.max(1, root.getInt(id + ".revision", 1)),
                            root.getLong(id + ".changed-at", 0)));
                }
            }
        }
    }

    /** Compares the catalogue with the stored fingerprints and bumps the revision of every item that changed. */
    public synchronized int update(ItemCatalog catalog) {
        int changed = 0;
        long now = System.currentTimeMillis();
        for (CustomItem item : catalog.all()) {
            Entry old = entries.get(item.id());
            if (old == null) {
                entries.put(item.id(), new Entry(item.version(), 1, now));
                changed++;
            } else if (!old.fingerprint().equals(item.version())) {
                entries.put(item.id(), new Entry(item.version(), old.revision() + 1, now));
                changed++;
            }
        }
        if (changed > 0) {
            save();
        }
        return changed;
    }

    /** The current revision of an item (1 when it has not been seen yet). */
    public synchronized int revision(String id) {
        Entry e = entries.get(id);
        return e == null ? 1 : e.revision();
    }

    /** When the item's definition last changed, or 0. */
    public synchronized long changedAt(String id) {
        Entry e = entries.get(id);
        return e == null ? 0 : e.changedAt();
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        entries.forEach((id, e) -> {
            yaml.set("items." + id + ".fingerprint", e.fingerprint());
            yaml.set("items." + id + ".revision", e.revision());
            yaml.set("items." + id + ".changed-at", e.changedAt());
        });
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save versions.yml", e);
        }
    }
}
