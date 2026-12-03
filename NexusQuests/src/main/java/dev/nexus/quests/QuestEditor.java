package dev.nexus.quests;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Changes quests.yml from in-game (the quest editor menus). Every change is checked, saved at once and the quests are
 * reloaded; player progress is never touched (objectives are matched by position, so changing an amount keeps it).
 */
public final class QuestEditor {

    public static final String PERMISSION = "nexusquests.admin.edit";

    private final NexusQuests plugin;

    public QuestEditor(NexusQuests plugin) {
        this.plugin = plugin;
    }

    private ConfigFile file() {
        return plugin.questsFile();
    }

    private void commit() {
        file().save();
        plugin.rebuild();
    }

    private static String path(String id) {
        return "quests." + id.toLowerCase(Locale.ROOT);
    }

    public boolean exists(String id) {
        return id != null && file().getSection(path(id)) != null;
    }

    public List<String> ids() {
        ConfigurationSection s = file().getSection("quests");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    public String get(String id, String key, String def) {
        return file().raw().getString(path(id) + "." + key, def);
    }

    private boolean set(String id, String key, Object value) {
        if (!exists(id)) {
            return false;
        }
        file().set(path(id) + "." + key, value);
        commit();
        return true;
    }

    /** A new quest with one objective (kill 10 zombies) so it loads; change it in the editor. */
    public boolean create(String id, QuestCategory type) {
        String key = id == null ? null : id.toLowerCase(Locale.ROOT);
        if (key == null || !key.matches(QuestCatalog.ID) || exists(key) || type == null) {
            return false;
        }
        String base = path(key);
        file().set(base + ".type", type.id());
        file().set(base + ".name", Character.toUpperCase(key.charAt(0)) + key.substring(1).replace('-', ' ').replace('_', ' '));
        file().set(base + ".icon", "BOOK");
        file().set(base + ".objectives", List.of(new LinkedHashMap<>(Map.of("type", "KILL", "targets", List.of("ZOMBIE"), "amount", 10))));
        file().set(base + ".rewards.money", 100);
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

    public boolean isEnabled(String id) {
        return exists(id) && file().raw().getBoolean(path(id) + ".enabled", true);
    }

    public boolean setEnabled(String id, boolean on) {
        return set(id, "enabled", on);
    }

    public boolean setName(String id, String name) {
        return name != null && !name.isBlank() && name.length() <= 256 && set(id, "name", name);
    }

    public boolean setIcon(String id, Material icon) {
        return icon != null && icon.isItem() && !icon.isAir() && set(id, "icon", icon.name());
    }

    /** Writes the kind under 'type' (older files used 'category' for it; that key is then left as the group). */
    public boolean setType(String id, QuestCategory type) {
        if (!exists(id) || type == null) {
            return false;
        }
        String base = path(id);
        if (!file().raw().contains(base + ".type") && QuestCategory.parse(file().raw().getString(base + ".category")) != null) {
            file().set(base + ".category", null);
        }
        file().set(base + ".type", type.id());
        commit();
        return true;
    }

    public QuestCategory type(String id) {
        QuestCategory c = QuestCategory.parse(get(id, "type", get(id, "category", "permanent")));
        return c == null ? QuestCategory.PERMANENT : c;
    }

    public boolean setNumber(String id, String key, long value) {
        boolean ok = switch (key) {
            case "weight" -> value >= 1 && value <= 1_000_000;
            case "min-level", "quest-xp", "cooldown", "max-completions" -> value >= 0 && value <= 1_000_000_000L;
            case "rewards.money" -> value >= 0 && value <= 1_000_000_000_000L;
            default -> false;
        };
        return ok && set(id, key, value);
    }

    public boolean setPermission(String id, String permission) {
        return permission != null && permission.matches("[A-Za-z0-9_.\\-]*|none") && set(id, "permission", permission.equals("none") ? "" : permission);
    }

    /** "none" clears it. */
    public boolean setNext(String id, String next) {
        if (next == null) {
            return false;
        }
        String n = next.trim().toLowerCase(Locale.ROOT);
        if (n.equals("none")) {
            return set(id, "next", null);
        }
        return !n.equals(id) && exists(n) && set(id, "next", n);
    }

    /** The NPC (Citizens id or name) that hands out the quest; "none" removes it. */
    public boolean setNpc(String id, String npc) {
        if (!exists(id) || npc == null || npc.isBlank() || npc.length() > 64) {
            return false;
        }
        file().set(path(id) + ".npcs", null);
        file().set(path(id) + ".npc", npc.equalsIgnoreCase("none") ? null : npc.trim());
        commit();
        return true;
    }

    public List<Map<?, ?>> objectives(String id) {
        return file().raw().getMapList(path(id) + ".objectives");
    }

    /** "TYPE amount [target ...]", e.g. "MINE 20 IRON_ORE DEEPSLATE_IRON_ORE" or "COLLECT 5 nexus:ruby". */
    public boolean addObjective(String id, String text) {
        if (!exists(id) || text == null) {
            return false;
        }
        String[] parts = text.trim().split("\\s+");
        if (parts.length < 2) {
            return false;
        }
        ObjectiveType type = ObjectiveType.parse(parts[0]);
        if (type == null || type == ObjectiveType.VISIT) {
            return false; // VISIT needs a location; add it in quests.yml or with /quests editor visit
        }
        int amount;
        try {
            amount = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", type.name());
        List<String> targets = new ArrayList<>();
        for (int i = 2; i < parts.length; i++) {
            targets.add(parts[i]);
        }
        if (!targets.isEmpty()) {
            o.put("targets", targets);
        }
        o.put("amount", amount);
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        if (QuestCatalog.objective(new MemoryConfiguration().createSection("o", o), id, 0, quiet) == null) {
            return false;
        }
        if (type == ObjectiveType.COLLECT) {
            for (String t : targets) {
                if (!t.contains(":") && ItemParser.parseMaterial(t) == null) {
                    return false;
                }
            }
        }
        List<Map<?, ?>> list = new ArrayList<>(objectives(id));
        list.add(o);
        return set(id, "objectives", list);
    }

    /** A VISIT objective at the given place. */
    public boolean addVisit(String id, String world, double x, double y, double z, double radius) {
        if (!exists(id) || world == null || radius < 1 || radius > 10_000) {
            return false;
        }
        List<Map<?, ?>> list = new ArrayList<>(objectives(id));
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", "VISIT");
        o.put("location", new LinkedHashMap<>(Map.of("world", world, "x", Math.round(x * 10) / 10.0, "y", Math.round(y * 10) / 10.0,
                "z", Math.round(z * 10) / 10.0, "radius", radius)));
        list.add(o);
        return set(id, "objectives", list);
    }

    /** Removes an objective (not the last one: a quest needs at least one). */
    public boolean removeObjective(String id, int index) {
        List<Map<?, ?>> list = new ArrayList<>(objectives(id));
        if (index < 0 || index >= list.size() || list.size() <= 1) {
            return false;
        }
        list.remove(index);
        return set(id, "objectives", list);
    }

    public boolean setObjectiveAmount(String id, int index, int amount) {
        List<Map<?, ?>> list = new ArrayList<>(objectives(id));
        if (index < 0 || index >= list.size() || amount < 1 || amount > 1_000_000) {
            return false;
        }
        Map<Object, Object> o = new LinkedHashMap<>(list.get(index));
        o.put("amount", amount);
        list.set(index, o);
        return set(id, "objectives", list);
    }
}
