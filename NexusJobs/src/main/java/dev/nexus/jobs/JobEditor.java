package dev.nexus.jobs;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Changes jobs.yml from in-game (the job editor menus and /jobs editor). Every change is checked, saved straight
 * away and the jobs are rebuilt; other entries and comments in jobs.yml are kept. Actions are edited by their
 * position in the file's {@code actions} list.
 */
public final class JobEditor {

    public static final String PERMISSION = "nexusjobs.admin.edit";

    private final NexusJobs plugin;

    public JobEditor(NexusJobs plugin) {
        this.plugin = plugin;
    }

    private ConfigFile file() {
        return plugin.jobsFile();
    }

    private void commit() {
        file().save();
        plugin.rebuildCatalog();
    }

    private static String path(String job) {
        return "jobs." + job.toLowerCase(Locale.ROOT);
    }

    public boolean exists(String job) {
        return file().getSection(path(job)) != null;
    }

    public boolean create(String id) {
        String key = id.toLowerCase(Locale.ROOT);
        if (!JobCatalog.ID.matcher(key).matches() || exists(key)) {
            return false;
        }
        String base = path(key);
        file().set(base + ".name", "<#4F8CFF>" + Character.toUpperCase(key.charAt(0)) + key.substring(1));
        file().set(base + ".icon", "BOOK");
        file().set(base + ".description", List.of());
        file().set(base + ".actions", List.of());
        commit();
        return true;
    }

    public boolean delete(String id) {
        if (!exists(id)) {
            return false;
        }
        file().set(path(id), null);
        commit();
        return true;
    }

    public boolean setName(String id, String name) {
        if (!exists(id) || name == null || name.isBlank() || name.length() > 128) {
            return false;
        }
        file().set(path(id) + ".name", name);
        commit();
        return true;
    }

    public boolean setIcon(String id, Material icon) {
        if (!exists(id) || icon == null || !icon.isItem() || icon.isAir()) {
            return false;
        }
        file().set(path(id) + ".icon", icon.name());
        commit();
        return true;
    }

    /** "" or "none" removes the permission. */
    public boolean setPermission(String id, String permission) {
        if (!exists(id) || permission == null || !permission.matches("[A-Za-z0-9_.\\-]*|none")) {
            return false;
        }
        file().set(path(id) + ".permission", permission.equals("none") ? "" : permission);
        commit();
        return true;
    }

    public boolean setMaxLevel(String id, int level) {
        if (!exists(id) || level < 1 || level > 10_000) {
            return false;
        }
        file().set(path(id) + ".max-level", level);
        commit();
        return true;
    }

    public boolean setIncomeBonus(String id, double percentPerLevel) {
        if (!exists(id) || percentPerLevel < 0 || percentPerLevel > 1000 || !Double.isFinite(percentPerLevel)) {
            return false;
        }
        file().set(path(id) + ".income-bonus-per-level", percentPerLevel);
        commit();
        return true;
    }

    /** A formula with {@code level}, or "none". */
    public boolean setSalary(String id, String formula) {
        if (!exists(id) || formula == null) {
            return false;
        }
        String f = formula.trim();
        if (!f.equalsIgnoreCase("none")) {
            try {
                Formula.parse(f, JobCatalog.FORMULA_VARS);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        file().set(path(id) + ".salary", f.equalsIgnoreCase("none") ? "none" : f);
        commit();
        return true;
    }

    /** The job's actions exactly as written in jobs.yml (also entries the catalogue skipped as invalid). */
    public List<Map<String, Object>> actions(String id) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<?, ?> m : file().raw().getMapList(path(id) + ".actions")) {
            Map<String, Object> copy = new LinkedHashMap<>();
            m.forEach((k, v) -> copy.put(String.valueOf(k), v));
            out.add(copy);
        }
        return out;
    }

    /**
     * Parses "TYPE money xp [targets...]" (e.g. {@code BLOCK_BREAK 0.5 2 *_ORE STONE}) and adds the action.
     * Returns false when the text is invalid.
     */
    public boolean addAction(String id, String text) {
        if (!exists(id) || text == null) {
            return false;
        }
        String[] parts = text.trim().split("\\s+");
        if (parts.length < 3) {
            return false;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", parts[0].toUpperCase(Locale.ROOT));
        try {
            map.put("money", Double.parseDouble(parts[1]));
            map.put("xp", Double.parseDouble(parts[2]));
        } catch (NumberFormatException e) {
            return false;
        }
        if (parts.length > 3) {
            map.put("targets", new ArrayList<>(Arrays.asList(parts).subList(3, parts.length)));
        }
        if (!valid(map)) {
            return false;
        }
        List<Map<String, Object>> list = actions(id);
        list.add(map);
        file().set(path(id) + ".actions", list);
        commit();
        return true;
    }

    public boolean removeAction(String id, int index) {
        List<Map<String, Object>> list = actions(id);
        if (index < 0 || index >= list.size()) {
            return false;
        }
        list.remove(index);
        file().set(path(id) + ".actions", list);
        commit();
        return true;
    }

    /** Sets {@code money} or {@code xp} of one action. */
    public boolean setActionValue(String id, int index, String key, double value) {
        List<Map<String, Object>> list = actions(id);
        if (index < 0 || index >= list.size() || !(key.equals("money") || key.equals("xp")) || value < 0 || !Double.isFinite(value)) {
            return false;
        }
        Map<String, Object> copy = new LinkedHashMap<>(list.get(index));
        copy.put(key, value);
        if (!valid(copy)) {
            return false;
        }
        list.set(index, copy);
        file().set(path(id) + ".actions", list);
        commit();
        return true;
    }

    /** Space-separated targets; "*" or "any" = everything. */
    public boolean setActionTargets(String id, int index, String text) {
        List<Map<String, Object>> list = actions(id);
        if (index < 0 || index >= list.size() || text == null || text.isBlank()) {
            return false;
        }
        Map<String, Object> copy = new LinkedHashMap<>(list.get(index));
        String t = text.trim();
        if (t.equals("*") || t.equalsIgnoreCase("any")) {
            copy.remove("targets");
        } else {
            copy.put("targets", new ArrayList<>(Arrays.asList(t.split("\\s+"))));
        }
        list.set(index, copy);
        file().set(path(id) + ".actions", list);
        commit();
        return true;
    }

    private boolean valid(Map<String, Object> map) {
        String type = String.valueOf(map.get("type"));
        boolean known = JobCatalog.EXTRA_TYPES.contains(type);
        if (!known) {
            try {
                ProgressType.valueOf(type);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        return ProgressSource.parse(map, JobCatalog.VALUE_KEYS, JobCatalog.EXTRA_TYPES, quiet, "editor") != null;
    }
}
