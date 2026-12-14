package dev.nexus.classes;

import dev.nexus.core.ability.AbilityAction;
import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** The classes from classes.yml. Entries that cannot be used are logged and skipped. */
public final class ClassCatalog {

    private final Map<String, ClassDef> byId;

    private ClassCatalog(Map<String, ClassDef> byId) {
        this.byId = byId;
    }

    public static ClassCatalog load(ConfigFile file, Logger log) {
        Map<String, ClassDef> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("classes");
        if (root != null) {
            for (String raw : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(raw);
                String id = raw.toLowerCase(Locale.ROOT);
                if (s == null) {
                    continue;
                }
                if (!id.matches("[a-z0-9_]{1,24}")) {
                    log.warning("classes." + raw + ": the id may only use letters, digits and underscores (up to 24); skipped.");
                    continue;
                }
                Role role;
                try {
                    role = Role.valueOf(s.getString("role", "DAMAGE").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning("classes." + raw + ": role must be TANK, HEALER or DAMAGE; skipped.");
                    continue;
                }
                Material icon = Material.matchMaterial(s.getString("icon", "IRON_SWORD"));
                List<ClassDef.AbilityDef> abilities = new ArrayList<>();
                ConfigurationSection as = s.getConfigurationSection("abilities");
                if (as != null) {
                    for (String aid : as.getKeys(false)) {
                        ClassDef.AbilityDef a = ability(as.getConfigurationSection(aid), aid, "", log, "classes." + raw + ".abilities." + aid);
                        if (a != null) {
                            abilities.add(a);
                        }
                    }
                }
                Map<String, ClassDef.SpecDef> specs = new LinkedHashMap<>();
                ConfigurationSection ss = s.getConfigurationSection("specs");
                if (ss != null) {
                    for (String sid : ss.getKeys(false)) {
                        ConfigurationSection sp = ss.getConfigurationSection(sid);
                        if (sp == null) {
                            continue;
                        }
                        String specId = sid.toLowerCase(Locale.ROOT);
                        specs.put(specId, new ClassDef.SpecDef(specId, sp.getString("name", sid), sp.getString("description", ""),
                                attributes(sp.getMapList("attributes"), log, "classes." + raw + ".specs." + sid)));
                        ConfigurationSection sas = sp.getConfigurationSection("abilities");
                        if (sas != null) {
                            for (String aid : sas.getKeys(false)) {
                                ClassDef.AbilityDef a = ability(sas.getConfigurationSection(aid), aid, specId, log, "classes." + raw + ".specs." + sid + ".abilities." + aid);
                                if (a != null) {
                                    abilities.add(a);
                                }
                            }
                        }
                    }
                }
                Set<String> weapons = new LinkedHashSet<>();
                for (String w : s.getStringList("proficiency.weapons")) {
                    weapons.add(w.trim().toUpperCase(Locale.ROOT));
                }
                Set<String> incompatible = new LinkedHashSet<>();
                for (String o : s.getStringList("incompatible-origins")) {
                    incompatible.add(o.toLowerCase(Locale.ROOT));
                }
                out.put(id, new ClassDef(id, s.getString("name", raw), icon == null ? Material.IRON_SWORD : icon, role, s.getString("description", ""),
                        Math.max(0, s.getDouble("price", 0)), Math.max(2, Math.min(100, s.getInt("max-level", 30))),
                        attributes(s.getMapList("attributes"), log, "classes." + raw), s.getDouble("damage-multiplier", 1.0), s.getDouble("heal-multiplier", 1.0),
                        Set.copyOf(weapons), s.getDouble("proficiency.off-weapon-multiplier", 0.7), List.copyOf(abilities), Math.max(1, s.getInt("spec-level", 10)),
                        Map.copyOf(specs), Set.copyOf(incompatible)));
            }
        }
        return new ClassCatalog(out);
    }

    private static ClassDef.AbilityDef ability(ConfigurationSection a, String id, String spec, Logger log, String where) {
        if (a == null) {
            return null;
        }
        ConfigurationSection action = a.getConfigurationSection("action");
        AbilityAction parsed = action == null ? null : AbilityAction.parse(action, log, where + ".action");
        if (parsed == null) {
            log.warning(where + ": needs a valid action; skipped.");
            return null;
        }
        return new ClassDef.AbilityDef(id.toLowerCase(Locale.ROOT), a.getString("name", id), a.getString("description", ""), Math.max(1, a.getInt("unlock-level", 1)),
                Math.max(0, a.getInt("cooldown", 10)), parsed, spec);
    }

    private static List<ClassDef.AttributeRule> attributes(List<Map<?, ?>> raw, Logger log, String where) {
        List<ClassDef.AttributeRule> out = new ArrayList<>();
        for (Map<?, ?> m : raw) {
            Attribute attr = attribute(String.valueOf(m.get("attribute")));
            if (attr == null) {
                log.warning(where + ".attributes: unknown attribute '" + m.get("attribute") + "'; skipped.");
                continue;
            }
            AttributeModifier.Operation op = AttributeModifier.Operation.ADD_NUMBER;
            if (m.get("operation") != null) {
                try {
                    op = AttributeModifier.Operation.valueOf(String.valueOf(m.get("operation")).toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning(where + ".attributes: unknown operation '" + m.get("operation") + "'; using ADD_NUMBER.");
                }
            }
            double base = m.get("base") instanceof Number n ? n.doubleValue() : 0;
            double per = m.get("per-level") instanceof Number n ? n.doubleValue() : 0;
            out.add(new ClassDef.AttributeRule(attr, base, per, op));
        }
        return List.copyOf(out);
    }

    public static Attribute attribute(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(name.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_')));
    }

    public ClassDef get(String id) {
        return id == null ? null : byId.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<ClassDef> all() {
        return byId.values();
    }

    public int size() {
        return byId.size();
    }
}
