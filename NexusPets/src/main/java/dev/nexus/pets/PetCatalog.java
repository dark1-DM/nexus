package dev.nexus.pets;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

public final class PetCatalog {

    private final Map<String, PetSpecies> species = new LinkedHashMap<>();

    public static PetCatalog load(ConfigurationSection root, Logger log) {
        PetCatalog c = new PetCatalog();
        if (root == null) {
            return c;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping pet " + id + ": the id may only have lower-case letters, digits and _.");
                continue;
            }
            EntityType type;
            try {
                type = EntityType.valueOf(s.getString("entity", "FOX").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                log.warning("Skipping pet " + id + ": unknown entity " + s.getString("entity"));
                continue;
            }
            if (type.getEntityClass() == null || !org.bukkit.entity.Mob.class.isAssignableFrom(type.getEntityClass())) {
                log.warning("Skipping pet " + id + ": " + type + " is not a mob.");
                continue;
            }
            Material icon = Material.matchMaterial(s.getString("icon", "BONE"));
            List<Material> foods = new ArrayList<>();
            for (String f : s.getStringList("foods")) {
                Material m = Material.matchMaterial(f);
                if (m != null) {
                    foods.add(m);
                }
            }
            ConfigurationSection st = s.getConfigurationSection("stats");
            List<PetSpecies.Passive> passives = new ArrayList<>();
            for (Map<?, ?> m : s.getMapList("passive")) {
                passives.add(new PetSpecies.Passive(m.containsKey("effect") ? "effect" : "attribute",
                        m.containsKey("effect") ? String.valueOf(m.get("effect")).toLowerCase(Locale.ROOT) : "",
                        m.containsKey("attribute") ? String.valueOf(m.get("attribute")).toLowerCase(Locale.ROOT) : "", num(m.get("amount"), 0),
                        num(m.get("per-level"), 0), (int) num(m.get("amplifier"), 0), (int) num(m.get("min-level"), 1), m.get("text") == null ? "" : String.valueOf(m.get("text"))));
            }
            ConfigurationSection a = s.getConfigurationSection("ability");
            PetSpecies.Ability ability = a == null ? null : new PetSpecies.Ability(a.getString("id", "ability"), a.getString("name", "Ability"),
                    a.getString("type", "heal").toLowerCase(Locale.ROOT), a.getDouble("amount", 4), a.getDouble("per-level", 0), a.getInt("cooldown", 60),
                    a.getInt("min-level", 1), a.getString("description", ""), a.getStringList("effects"));
            ConfigurationSection ev = s.getConfigurationSection("evolve");
            PetSpecies.Evolution evolution = ev == null ? null : new PetSpecies.Evolution(ev.getInt("level", 10), ev.getString("into", ""), ev.getDouble("cost", 0));
            Map<String, String> skins = new LinkedHashMap<>();
            ConfigurationSection sk = s.getConfigurationSection("skins");
            if (sk != null) {
                for (String k : sk.getKeys(false)) {
                    skins.put(k, sk.getString(k, ""));
                }
            }
            c.species.put(id, new PetSpecies(id, s.getString("name", id), type, s.getString("rarity", "common"), icon == null ? Material.BONE : icon,
                    s.getString("description", ""), s.getBoolean("baby", false), foods, st == null ? 12 : st.getDouble("health", 12),
                    st == null ? 1 : st.getDouble("health-per-level", 1), st == null ? 2 : st.getDouble("damage", 2),
                    st == null ? 0.5 : st.getDouble("damage-per-level", 0.5), st == null ? 1.1 : st.getDouble("speed", 1.1), passives, ability, evolution,
                    skins, s.getString("default-skin", skins.isEmpty() ? "" : skins.keySet().iterator().next())));
        }
        return c;
    }

    private static double num(Object o, double def) {
        return o instanceof Number n ? n.doubleValue() : def;
    }

    public PetSpecies get(String id) {
        return id == null ? null : species.get(id.toLowerCase(Locale.ROOT));
    }

    public List<PetSpecies> all() {
        return List.copyOf(species.values());
    }

    public int size() {
        return species.size();
    }
}
