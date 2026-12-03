package dev.nexus.origins;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.KeyFilter;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import dev.nexus.core.util.Formula;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffectType;

import dev.nexus.core.ability.AbilityAction;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Origins read from origins.yml. Invalid entries are skipped with a warning naming the path. */
public final class OriginCatalog {

    public static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    static final Set<String> FORMULA_VARS = Set.of("level");

    private final Map<String, Origin> origins;

    private OriginCatalog(Map<String, Origin> origins) {
        this.origins = origins;
    }

    public static OriginCatalog load(ConfigFile file, ConfigFile config, Logger log) {
        Formula fallback = Formula.parseOr(config.getString("levels.xp-formula", "150 + 50 * (level - 1) ^ 1.3"),
                "150 + 50 * (level - 1) ^ 1.3", FORMULA_VARS, log, "config.yml levels.xp-formula");
        int defaultMax = Math.max(1, config.getInt("levels.max-level", 30));
        Map<String, Origin> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("origins");
        if (root == null) {
            log.warning("origins.yml has no 'origins' section; no origins are loaded.");
            return new OriginCatalog(out);
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            String where = "origins.yml origins." + id;
            if (s == null) {
                continue;
            }
            String key = id.toLowerCase(Locale.ROOT);
            if (!ID.matcher(key).matches()) {
                log.warning(where + ": origin ids may only use a-z, 0-9, _ and - (max 32); skipped.");
                continue;
            }
            if (!s.getBoolean("enabled", true)) {
                continue;
            }
            Material icon = Material.matchMaterial(s.getString("icon", "PLAYER_HEAD"));
            if (icon == null || !icon.isItem()) {
                log.warning(where + ".icon: unknown item '" + s.getString("icon") + "', using PLAYER_HEAD.");
                icon = Material.PLAYER_HEAD;
            }
            Formula formula = s.isString("xp-formula")
                    ? Formula.parseOr(s.getString("xp-formula"), fallback.text(), FORMULA_VARS, log, where + ".xp-formula")
                    : fallback;
            out.put(key, new Origin(key, s.getString("name", id), icon, s.getStringList("description"),
                    s.getStringList("strengths"), s.getStringList("weaknesses"), s.getString("permission", ""),
                    s.getString("impact", ""), attributes(s.getConfigurationSection("attributes"), log, where + ".attributes"),
                    effects(s.getMapList("effects"), log, where + ".effects"),
                    passives(s.getMapList("passives"), log, where + ".passives"),
                    abilities(s.getConfigurationSection("abilities"), log, where + ".abilities"),
                    Math.max(1, s.getInt("max-level", defaultMax)), formula,
                    ProgressSource.parseList(s.getMapList("xp-sources"), List.of("xp"), List.of(), log, where + ".xp-sources"),
                    LevelRewards.parse(s.getConfigurationSection("rewards"), log, where + ".rewards"),
                    lower(s.getStringList("recipes"))));
        }
        return new OriginCatalog(out);
    }

    private static List<String> lower(List<String> in) {
        List<String> out = new ArrayList<>();
        in.forEach(x -> out.add(x.toLowerCase(Locale.ROOT)));
        return List.copyOf(out);
    }

    public static Attribute attribute(String name) {
        if (name == null) {
            return null;
        }
        return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT).replace('-', '_')));
    }

    public static PotionEffectType effect(String name) {
        return AbilityAction.effect(name);
    }

    /**
     * {@code name: 4} adds 4; {@code name: "10%"} adds 10 %; {@code name: {amount, per-level, operation: number|scalar}}.
     */
    static List<Origin.AttributeMod> attributes(ConfigurationSection sec, Logger log, String where) {
        List<Origin.AttributeMod> out = new ArrayList<>();
        if (sec == null) {
            return out;
        }
        for (String name : sec.getKeys(false)) {
            Origin.AttributeMod mod = attribute(name, sec.get(name), log, where + "." + name);
            if (mod != null) {
                out.add(mod);
            }
        }
        return List.copyOf(out);
    }

    /** Parses one attribute entry; also used by the editor. Returns null (logged) when invalid. */
    public static Origin.AttributeMod attribute(String name, Object raw, Logger log, String where) {
        Attribute attr = attribute(name);
        if (attr == null) {
            log.warning(where + ": unknown attribute '" + name + "'; skipped.");
            return null;
        }
        double amount;
        double perLevel = 0;
        AttributeModifier.Operation op = AttributeModifier.Operation.ADD_NUMBER;
        try {
            if (raw instanceof ConfigurationSection cs) {
                amount = cs.getDouble("amount", 0);
                perLevel = cs.getDouble("per-level", 0);
                op = "scalar".equalsIgnoreCase(cs.getString("operation", "number"))
                        ? AttributeModifier.Operation.ADD_SCALAR : AttributeModifier.Operation.ADD_NUMBER;
            } else if (raw instanceof Map<?, ?> m) {
                amount = m.get("amount") instanceof Number n ? n.doubleValue() : 0;
                perLevel = m.get("per-level") instanceof Number n2 ? n2.doubleValue() : 0;
                op = "scalar".equalsIgnoreCase(String.valueOf(m.get("operation")))
                        ? AttributeModifier.Operation.ADD_SCALAR : AttributeModifier.Operation.ADD_NUMBER;
            } else if (raw instanceof Number n) {
                amount = n.doubleValue();
            } else {
                String t = String.valueOf(raw).trim();
                if (t.endsWith("%")) {
                    amount = Double.parseDouble(t.substring(0, t.length() - 1).trim()) / 100.0;
                    op = AttributeModifier.Operation.ADD_SCALAR;
                } else {
                    amount = Double.parseDouble(t);
                }
            }
        } catch (NumberFormatException e) {
            log.warning(where + ": '" + raw + "' is not a number or percentage; skipped.");
            return null;
        }
        if (!Double.isFinite(amount) || !Double.isFinite(perLevel)) {
            log.warning(where + ": not a finite number; skipped.");
            return null;
        }
        return new Origin.AttributeMod(attr, amount, perLevel, op);
    }

    static Origin.Condition condition(Object raw, Logger log, String where) {
        if (raw == null) {
            return Origin.Condition.ALWAYS;
        }
        try {
            return Origin.Condition.valueOf(String.valueOf(raw).toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            log.warning(where + ": unknown condition '" + raw + "', using ALWAYS.");
            return Origin.Condition.ALWAYS;
        }
    }

    private static int level(Map<?, ?> m) {
        return m.get("level") instanceof Number n ? Math.max(1, n.intValue()) : 1;
    }

    static List<Origin.ConditionalEffect> effects(List<Map<?, ?>> list, Logger log, String where) {
        List<Origin.ConditionalEffect> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Map<?, ?> m = list.get(i);
            String w = where + "[" + i + "]";
            PotionEffectType type = effect(String.valueOf(m.get("effect")));
            if (type == null) {
                log.warning(w + ": unknown effect '" + m.get("effect") + "'; skipped.");
                continue;
            }
            int amp = m.get("amplifier") instanceof Number n ? Math.max(0, Math.min(9, n.intValue())) : 0;
            out.add(new Origin.ConditionalEffect(type, amp, condition(m.get("when"), log, w), level(m)));
        }
        return List.copyOf(out);
    }

    static List<Origin.Passive> passives(List<Map<?, ?>> list, Logger log, String where) {
        List<Origin.Passive> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Map<?, ?> m = list.get(i);
            String w = where + "[" + i + "]";
            Origin.PassiveType type;
            try {
                type = Origin.PassiveType.valueOf(String.valueOf(m.get("type")).toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException e) {
                log.warning(w + ": unknown passive type '" + m.get("type") + "'; skipped.");
                continue;
            }
            double value = m.get("value") instanceof Number n ? n.doubleValue() : 1;
            if (!Double.isFinite(value) || value < 0) {
                log.warning(w + ": 'value' must be 0 or more; skipped.");
                continue;
            }
            List<String> targets = new ArrayList<>();
            if (m.get("targets") instanceof Collection<?> c) {
                c.forEach(o -> targets.add(String.valueOf(o)));
            }
            Set<EntityDamageEvent.DamageCause> causes = EnumSet.noneOf(EntityDamageEvent.DamageCause.class);
            if (m.get("causes") instanceof Collection<?> c) {
                for (Object o : c) {
                    try {
                        causes.add(EntityDamageEvent.DamageCause.valueOf(String.valueOf(o).toUpperCase(Locale.ROOT)));
                    } catch (IllegalArgumentException e) {
                        log.warning(w + ".causes: unknown damage cause '" + o + "'; ignored.");
                    }
                }
            }
            KeyFilter filter = targets.isEmpty() ? KeyFilter.ANY : KeyFilter.parse(targets, log, w + ".targets");
            out.add(new Origin.Passive(type, value, filter, Set.copyOf(causes), condition(m.get("when"), log, w), level(m)));
        }
        return List.copyOf(out);
    }

    static List<Origin.Ability> abilities(ConfigurationSection sec, Logger log, String where) {
        List<Origin.Ability> out = new ArrayList<>();
        if (sec == null) {
            return out;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection a = sec.getConfigurationSection(id);
            String w = where + "." + id;
            if (a == null) {
                continue;
            }
            AbilityAction action = AbilityAction.parse(a, log, w);
            if (action == null) {
                continue;
            }
            out.add(new Origin.Ability(id.toLowerCase(Locale.ROOT), a.getString("name", id), a.getStringList("description"),
                    action, Math.max(0, a.getInt("cooldown", 30)), Math.max(1, a.getInt("unlock-level", 1))));
        }
        return List.copyOf(out);
    }

    public Collection<Origin> all() {
        return origins.values();
    }

    public Origin get(String id) {
        return id == null ? null : origins.get(id.toLowerCase(Locale.ROOT));
    }

    public List<String> ids() {
        return List.copyOf(origins.keySet());
    }

    public int size() {
        return origins.size();
    }
}
