package dev.nexus.magic;

import dev.nexus.core.ability.AbilityAction;
import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** The spells from spells.yml. Entries that cannot be used are logged and skipped. */
public final class MagicCatalog {

    private final Map<String, SpellDef> byId;

    private MagicCatalog(Map<String, SpellDef> byId) {
        this.byId = byId;
    }

    public static MagicCatalog load(ConfigFile file, Set<EntityType> allowedSummons, Logger log) {
        Map<String, SpellDef> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("spells");
        if (root != null) {
            for (String raw : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(raw);
                String id = raw.toLowerCase(Locale.ROOT);
                String where = "spells." + raw;
                if (s == null) {
                    continue;
                }
                if (!id.matches("[a-z0-9_]{1,24}")) {
                    log.warning(where + ": the id may only use letters, digits and underscores (up to 24); skipped.");
                    continue;
                }
                SpellType type;
                try {
                    type = SpellType.valueOf(s.getString("type", "").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning(where + ": type must be PROJECTILE, AREA, BUFF, SUMMON or UTILITY; skipped.");
                    continue;
                }
                AbilityAction action = null;
                if (type == SpellType.AREA || type == SpellType.BUFF || type == SpellType.UTILITY) {
                    ConfigurationSection a = s.getConfigurationSection("action");
                    action = a == null ? null : AbilityAction.parse(a, log, where + ".action");
                    if (action == null) {
                        log.warning(where + ": a " + type + " spell needs a valid action; skipped.");
                        continue;
                    }
                    if (action.type() == dev.nexus.core.ability.AbilityType.COMMAND && !s.getBoolean("allow-command", false)) {
                        log.warning(where + ": COMMAND actions need 'allow-command: true' on the spell; skipped.");
                        continue;
                    }
                }
                EntityType summon = null;
                if (type == SpellType.SUMMON) {
                    try {
                        summon = EntityType.valueOf(s.getString("summon.entity", "").toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        summon = null;
                    }
                    if (summon == null || !allowedSummons.contains(summon)) {
                        log.warning(where + ".summon.entity: must be one of " + allowedSummons + "; skipped.");
                        continue;
                    }
                }
                Particle particle = Particle.FLAME;
                try {
                    particle = Particle.valueOf(s.getString("particle", "FLAME").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning(where + ".particle: unknown particle; using FLAME.");
                }
                Material icon = Material.matchMaterial(s.getString("icon", "BLAZE_POWDER"));
                SpellDef.Recipe recipe = null;
                ConfigurationSection c = s.getConfigurationSection("craft");
                if (c != null) {
                    Map<Material, Integer> comps = new LinkedHashMap<>();
                    ConfigurationSection cs = c.getConfigurationSection("components");
                    if (cs != null) {
                        for (String m : cs.getKeys(false)) {
                            Material mat = Material.matchMaterial(m);
                            if (mat != null && cs.getInt(m) > 0) {
                                comps.put(mat, Math.min(64, cs.getInt(m)));
                            } else {
                                log.warning(where + ".craft.components: unknown material '" + m + "'; ignored.");
                            }
                        }
                    }
                    List<String> requires = new ArrayList<>();
                    for (String r : c.getStringList("requires-learned")) {
                        requires.add(r.toLowerCase(Locale.ROOT));
                    }
                    if (!comps.isEmpty()) {
                        recipe = new SpellDef.Recipe(Map.copyOf(comps), Math.max(0, c.getDouble("cost", 0)), List.copyOf(new LinkedHashSet<>(requires)));
                    }
                }
                out.put(id, new SpellDef(id, s.getString("name", raw), s.getString("school", "arcane").toLowerCase(Locale.ROOT), type, icon == null ? Material.BLAZE_POWDER : icon,
                        Math.max(0, s.getInt("mana", 10)), Math.max(0, s.getInt("cooldown", 5)), s.getString("description", ""), Math.max(0, s.getDouble("damage", 0)),
                        Math.max(1, Math.min(48, s.getDouble("range", 24))), Math.max(0, s.getInt("fire-ticks", 0)), particle, action, summon,
                        Math.max(1, Math.min(5, s.getInt("summon.count", 1))), Math.max(5, Math.min(300, s.getInt("summon.seconds", 30))), recipe));
            }
        }
        return new MagicCatalog(out);
    }

    public SpellDef get(String id) {
        return id == null ? null : byId.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<SpellDef> all() {
        return byId.values();
    }

    public int size() {
        return byId.size();
    }
}
