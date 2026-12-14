package dev.nexus.hub.catalog;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * The plugin list read from catalog.yml. Entries with a mistake (unknown category, bad icon, bad id) are skipped
 * with a warning in the log instead of stopping the whole menu.
 */
public final class HubCatalog {

    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern COMMAND = Pattern.compile("[a-z0-9_:-]+( [A-Za-z0-9_<>\\[\\]|-]+)*");

    private final Map<String, Category> categories;
    private final Map<String, GuideEntry> entries;
    private final GuideEntry start;

    private HubCatalog(Map<String, Category> categories, Map<String, GuideEntry> entries, GuideEntry start) {
        this.categories = categories;
        this.entries = entries;
        this.start = start;
    }

    public static HubCatalog load(ConfigurationSection root, Logger log) {
        Map<String, Category> categories = new LinkedHashMap<>();
        ConfigurationSection cats = root.getConfigurationSection("categories");
        if (cats != null) {
            for (String id : cats.getKeys(false)) {
                ConfigurationSection c = cats.getConfigurationSection(id);
                Material icon = c == null ? null : material(c.getString("icon"));
                if (c == null || icon == null || !ID.matcher(id).matches()) {
                    log.warning("catalog.yml: category '" + id + "' needs an id of letters/digits and a valid icon; skipped.");
                    continue;
                }
                categories.put(id, new Category(id, icon, c.getString("name", id), c.getString("description", "")));
            }
        }
        Map<String, GuideEntry> entries = new LinkedHashMap<>();
        ConfigurationSection list = root.getConfigurationSection("entries");
        if (list != null) {
            for (String id : list.getKeys(false)) {
                ConfigurationSection s = list.getConfigurationSection(id);
                GuideEntry entry = s == null ? null : parse(id, s, categories, log);
                if (entry != null) {
                    entries.put(id, entry);
                }
            }
        }
        GuideEntry start = null;
        ConfigurationSection st = root.getConfigurationSection("getting-started");
        if (st != null) {
            start = parse("getting-started", st, null, log);
        }
        if (start == null) {
            start = new GuideEntry("getting-started", "", "", Material.WRITABLE_BOOK, "Getting started",
                    "How this server works.", "", "", List.of(), List.of(), List.of(), List.of());
        }
        return new HubCatalog(categories, entries, start);
    }

    private static GuideEntry parse(String id, ConfigurationSection s, Map<String, Category> categories, Logger log) {
        if (!ID.matcher(id).matches()) {
            log.warning("catalog.yml: entry id '" + id + "' may only use a-z, 0-9, - and _; skipped.");
            return null;
        }
        Material icon = material(s.getString("icon"));
        if (icon == null) {
            log.warning("catalog.yml: entry '" + id + "' has no valid icon; skipped.");
            return null;
        }
        String category = s.getString("category", "");
        if (categories != null && !categories.containsKey(category)) {
            log.warning("catalog.yml: entry '" + id + "' uses the unknown category '" + category + "'; skipped.");
            return null;
        }
        String command = s.getString("command", "").trim();
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (!command.isEmpty() && !COMMAND.matcher(command.toLowerCase(Locale.ROOT)).matches()) {
            log.warning("catalog.yml: entry '" + id + "' has an odd command '" + command + "'; skipped.");
            return null;
        }
        return new GuideEntry(id, s.getString("plugin", "").trim(), category, icon, s.getString("name", id),
                s.getString("summary", ""), command, s.getString("permission", "").trim(),
                s.getStringList("what"), s.getStringList("how"), s.getStringList("tips"), s.getStringList("needs"));
    }

    private static Material material(String name) {
        return name == null ? null : Material.matchMaterial(name);
    }

    public List<Category> categories() {
        return List.copyOf(categories.values());
    }

    public Optional<Category> category(String id) {
        return Optional.ofNullable(categories.get(id));
    }

    public List<GuideEntry> entries() {
        return List.copyOf(entries.values());
    }

    public Optional<GuideEntry> entry(String id) {
        return Optional.ofNullable(entries.get(id.toLowerCase(Locale.ROOT)));
    }

    /** The page for new players; always present. */
    public GuideEntry gettingStarted() {
        return start;
    }

    /** True when the plugin behind the entry is running (entries without a plugin always count). */
    public static boolean installed(PluginManager plugins, GuideEntry entry) {
        return entry.plugin().isBlank() || plugins.isPluginEnabled(entry.plugin());
    }

    /** True when the plugin is running and the player has the entry's permission. */
    public static boolean visibleTo(PluginManager plugins, Player player, GuideEntry entry) {
        return installed(plugins, entry) && (entry.permission().isBlank() || player.hasPermission(entry.permission()));
    }

    /** Entries the player may use, sorted by name. */
    public List<GuideEntry> visible(PluginManager plugins, Player player, String categoryId) {
        List<GuideEntry> out = new ArrayList<>();
        for (GuideEntry e : entries.values()) {
            if ((categoryId == null || e.category().equals(categoryId)) && visibleTo(plugins, player, e)) {
                out.add(e);
            }
        }
        out.sort(Comparator.comparing(e -> e.name().toLowerCase(Locale.ROOT)));
        return out;
    }
}
