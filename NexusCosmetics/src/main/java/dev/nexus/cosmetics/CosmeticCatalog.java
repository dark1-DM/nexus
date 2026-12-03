package dev.nexus.cosmetics;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Every cosmetic and rarity from cosmetics.yml, in file order. Broken entries are skipped with a warning. */
public final class CosmeticCatalog {

    /** A rarity: display name and the colour used for cosmetic names. */
    public record Rarity(String id, String name, String color) {
    }

    private final Map<String, Cosmetic> cosmetics;
    private final Map<CosmeticType, List<Cosmetic>> byType;
    private final Map<String, Rarity> rarities;

    private CosmeticCatalog(Map<String, Cosmetic> cosmetics, Map<String, Rarity> rarities) {
        this.cosmetics = Collections.unmodifiableMap(cosmetics);
        this.rarities = Collections.unmodifiableMap(rarities);
        Map<CosmeticType, List<Cosmetic>> types = new EnumMap<>(CosmeticType.class);
        for (CosmeticType t : CosmeticType.values()) {
            types.put(t, new ArrayList<>());
        }
        for (Cosmetic c : cosmetics.values()) {
            types.get(c.type()).add(c);
        }
        types.replaceAll((t, l) -> List.copyOf(l));
        this.byType = types;
    }

    public static CosmeticCatalog load(ConfigFile file, Logger log) {
        Map<String, Rarity> rarities = new LinkedHashMap<>();
        ConfigurationSection rs = file.getSection("rarities");
        if (rs != null) {
            for (String id : rs.getKeys(false)) {
                ConfigurationSection r = rs.getConfigurationSection(id);
                String key = id.toLowerCase(Locale.ROOT);
                rarities.put(key, new Rarity(key, r == null ? id : r.getString("name", id),
                        r == null ? "<white>" : r.getString("color", "<white>")));
            }
        }
        Map<String, Cosmetic> cosmetics = new LinkedHashMap<>();
        ConfigurationSection cs = file.getSection("cosmetics");
        if (cs != null) {
            for (String rawId : cs.getKeys(false)) {
                String id = rawId.toLowerCase(Locale.ROOT);
                ConfigurationSection c = cs.getConfigurationSection(rawId);
                if (c == null) {
                    continue;
                }
                if (!id.matches("[a-z0-9_-]{1,48}")) {
                    log.warning("Cosmetic '" + rawId + "' skipped: ids may only use a-z, 0-9, - and _ (at most 48).");
                    continue;
                }
                try {
                    cosmetics.put(id, parse(id, c, rarities));
                } catch (IllegalArgumentException e) {
                    log.warning("Cosmetic '" + rawId + "' skipped: " + e.getMessage() + ".");
                }
            }
        }
        return new CosmeticCatalog(cosmetics, rarities);
    }

    private static Cosmetic parse(String id, ConfigurationSection c, Map<String, Rarity> rarities) {
        CosmeticType type = CosmeticType.parse(c.getString("type"));
        if (type == null) {
            throw new IllegalArgumentException("unknown type '" + c.getString("type") + "' (particle, trail, join, kill, victory, pet)");
        }
        Material icon = Material.matchMaterial(c.getString("icon", "NETHER_STAR"));
        if (icon == null || !icon.isItem() || icon.isAir()) {
            throw new IllegalArgumentException("unknown icon '" + c.getString("icon") + "'");
        }
        String rarity = c.getString("rarity", "common").toLowerCase(Locale.ROOT);
        if (!rarities.isEmpty() && !rarities.containsKey(rarity)) {
            throw new IllegalArgumentException("unknown rarity '" + rarity + "' (add it under rarities)");
        }
        Cosmetic.Unlock unlock;
        try {
            unlock = Cosmetic.Unlock.valueOf(c.getString("unlock", "permission").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown unlock '" + c.getString("unlock") + "' (permission, free, purchase)");
        }
        double price = c.getDouble("price", 0);
        if (unlock == Cosmetic.Unlock.PURCHASE && price <= 0) {
            throw new IllegalArgumentException("unlock: purchase needs a price above 0");
        }
        String permission = c.getString("permission", "");
        if (permission == null || permission.isBlank()) {
            permission = "nexuscosmetics.cosmetic." + id;
        }
        EffectSpec effect = null;
        PetSpec pet = null;
        if (type == CosmeticType.PET) {
            pet = PetSpec.parse(c.getConfigurationSection("pet"));
        } else {
            effect = EffectSpec.parse(c.getConfigurationSection("effect"), type);
        }
        return new Cosmetic(id, type, c.getString("name", id), icon, c.getStringList("description"), rarity, unlock,
                Math.max(0, price), permission, effect, pet);
    }

    public Cosmetic get(String id) {
        return id == null ? null : cosmetics.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<Cosmetic> all() {
        return cosmetics.values();
    }

    public List<Cosmetic> of(CosmeticType type) {
        return byType.get(type);
    }

    public List<String> ids() {
        return List.copyOf(cosmetics.keySet());
    }

    public int size() {
        return cosmetics.size();
    }

    public Rarity rarity(String id) {
        Rarity r = rarities.get(id);
        return r != null ? r : new Rarity(id, id, "<white>");
    }
}
