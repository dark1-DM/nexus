package dev.nexus.quests;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.progress.KeyFilter;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Quests from quests.yml. Invalid quests and objectives are logged and skipped. */
public final class QuestCatalog {

    public static final String ID = "[a-z0-9_-]{1,48}";

    private final Map<String, Quest> quests = new LinkedHashMap<>();

    public QuestCatalog(ConfigFile file, Logger log) {
        load(file, log);
    }

    /** VISIT objectives by lower-case world name, so a move only looks at the places of the player's own world. */
    private volatile Map<String, List<VisitSpot>> visitIndex = Map.of();

    /** One VISIT objective: the quest it belongs to, its position in the quest and its place. */
    public record VisitSpot(Quest quest, int index, dev.nexus.core.util.Area area) {
    }

    /** The VISIT objectives in a world (empty when there are none). */
    public List<VisitSpot> visitsIn(String world) {
        return visitIndex.getOrDefault(world.toLowerCase(Locale.ROOT), List.of());
    }

    /** True when any quest has a VISIT objective. */
    public boolean hasVisits() {
        return !visitIndex.isEmpty();
    }

    private void indexVisits() {
        Map<String, List<VisitSpot>> index = new java.util.HashMap<>();
        for (Quest q : quests.values()) {
            for (int i = 0; i < q.objectives().size(); i++) {
                Objective o = q.objectives().get(i);
                if (o.type() == ObjectiveType.VISIT && o.area() != null) {
                    index.computeIfAbsent(o.area().world().toLowerCase(Locale.ROOT), w -> new ArrayList<>())
                            .add(new VisitSpot(q, i, o.area()));
                }
            }
        }
        index.replaceAll((w, l) -> List.copyOf(l));
        visitIndex = Map.copyOf(index);
    }

    public void load(ConfigFile file, Logger log) {
        quests.clear();
        visitIndex = Map.of();
        loadQuests(file, log);
        indexVisits();
    }

    private void loadQuests(ConfigFile file, Logger log) {
        ConfigurationSection root = file.getSection("quests");
        if (root == null) {
            log.warning("quests.yml has no 'quests' section.");
            return;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            String id = key.toLowerCase(Locale.ROOT);
            if (s == null || !s.getBoolean("enabled", true)) {
                continue;
            }
            if (!id.matches(ID)) {
                log.warning("Skipping quest '" + key + "': ids use a-z, 0-9, _ and - (max 48).");
                continue;
            }
            Quest q = quest(id, s, log);
            if (q != null) {
                quests.put(id, q);
            }
        }
        // A chain: the next quest needs this one.
        for (Quest q : List.copyOf(quests.values())) {
            Quest next = quests.get(q.next());
            if (!q.next().isEmpty() && next == null) {
                log.warning("Quest '" + q.id() + "': next quest '" + q.next() + "' doesn't exist.");
            } else if (next != null && !next.requires().contains(q.id())) {
                List<String> req = new ArrayList<>(next.requires());
                req.add(q.id());
                quests.put(next.id(), with(next, List.copyOf(req)));
            }
        }
        for (Quest q : quests.values()) {
            for (String r : q.requires()) {
                if (!quests.containsKey(r)) {
                    log.warning("Quest '" + q.id() + "' requires unknown quest '" + r + "'; it can't be unlocked.");
                }
            }
        }
    }

    private static Quest with(Quest q, List<String> requires) {
        return new Quest(q.id(), q.category(), q.group(), q.name(), q.icon(), q.description(), q.objectives(), q.permission(),
                requires, q.weight(), q.rewards(), q.minLevel(), q.questXp(), q.cooldownSeconds(), q.maxCompletions(), q.next(),
                q.npcs(), q.needsAccept(), q.turnInAtNpc());
    }

    static Quest quest(String id, ConfigurationSection s, Logger log) {
        // 'type' is the kind; older files used 'category' for it.
        String typeText = s.getString("type", s.getString("category", "permanent"));
        QuestCategory category = QuestCategory.parse(typeText);
        if (category == null) {
            log.warning("Quest '" + id + "' has an unknown type '" + typeText + "'; use daily, weekly, story, repeatable or permanent.");
            return null;
        }
        String group = s.contains("type") ? s.getString("category", s.getString("group", "")) : s.getString("group", "");
        List<Objective> objectives = new ArrayList<>();
        int i = 0;
        for (Map<?, ?> map : s.getMapList("objectives")) {
            Objective o = objective(new MemoryConfiguration().createSection("o", map), id, i++, log);
            if (o != null) {
                objectives.add(o);
            }
        }
        if (objectives.isEmpty()) {
            log.warning("Quest '" + id + "' has no valid objectives; skipped.");
            return null;
        }
        Material icon = ItemParser.parseMaterial(s.getString("icon", "BOOK"));
        List<String> npcs = new ArrayList<>(s.getStringList("npcs"));
        if (s.isString("npc") || s.isInt("npc")) {
            npcs.add(String.valueOf(s.get("npc")));
        }
        boolean needsAccept = s.getBoolean("accept", !npcs.isEmpty()) && category != QuestCategory.DAILY && category != QuestCategory.WEEKLY;
        return new Quest(id, category, group == null ? "" : group.toLowerCase(Locale.ROOT), s.getString("name", id),
                icon == null ? Material.BOOK : icon, s.getStringList("description"), List.copyOf(objectives),
                s.getString("permission", ""), s.getStringList("requires").stream().map(r -> r.toLowerCase(Locale.ROOT)).toList(),
                Math.max(1, s.getInt("weight", 1)), RewardBundle.parse(s.getConfigurationSection("rewards"), log),
                Math.max(0, s.getInt("min-level", 0)), Math.max(0, s.getLong("quest-xp", 0)),
                Math.max(0, s.getLong("cooldown", 0)), Math.max(0, s.getInt("max-completions", 0)),
                s.getString("next", "").toLowerCase(Locale.ROOT), List.copyOf(npcs), needsAccept,
                !npcs.isEmpty() && s.getBoolean("turn-in-at-npc", true));
    }

    static Objective objective(ConfigurationSection o, String quest, int index, Logger log) {
        String where = "quests.yml " + quest + " objective " + (index + 1);
        ObjectiveType type = ObjectiveType.parse(o.getString("type"));
        int amount = o.getInt("amount", 1);
        if (type == null || amount <= 0) {
            log.warning(where + " needs a valid type and an amount above 0.");
            return null;
        }
        List<String> raw = new ArrayList<>(o.getStringList("targets"));
        if (o.isString("target") || o.isInt("target")) {
            raw.add(String.valueOf(o.get("target")));
        }
        dev.nexus.core.util.Area area = null;
        if (type == ObjectiveType.VISIT) {
            area = dev.nexus.core.util.Area.parse(o.getConfigurationSection("location"), 5, log, where + " VISIT location");
            if (area == null) {
                return null;
            }
            amount = 1;
        }
        List<String> targets = new ArrayList<>();
        for (String t : raw) {
            if (t != null && !t.isBlank()) {
                targets.add(type == ObjectiveType.COMPLETE ? t.trim().toLowerCase(Locale.ROOT) : t.trim());
            }
        }
        if (type == ObjectiveType.NPC && targets.isEmpty()) {
            log.warning(where + ": NPC needs the NPC id or name as target; skipped.");
            return null;
        }
        if (type == ObjectiveType.COLLECT) {
            for (String t : targets) {
                if (!t.contains(":") && ItemParser.parseMaterial(t) == null) {
                    log.warning(where + ": unknown item '" + t + "'; ignored.");
                }
            }
        }
        List<String> eventTargets = targets.stream().filter(t -> !t.contains(":")).toList();
        KeyFilter filter = switch (type) {
            case NPC, COMPLETE, VISIT -> KeyFilter.ANY;
            default -> eventTargets.isEmpty() && !targets.isEmpty() ? KeyFilter.parse(List.of("__NONE__"), null, where)
                    : KeyFilter.parse(eventTargets, log, where);
        };
        return new Objective(type, List.copyOf(targets), filter, amount, o.getString("description", ""), area,
                o.getBoolean("take", false));
    }

    public List<Quest> all() {
        return List.copyOf(quests.values());
    }

    public List<Quest> of(QuestCategory category) {
        return quests.values().stream().filter(q -> q.category() == category).toList();
    }

    public Quest get(String id) {
        return id == null ? null : quests.get(id.toLowerCase(Locale.ROOT));
    }

    public List<String> ids() {
        return new ArrayList<>(quests.keySet());
    }
}
