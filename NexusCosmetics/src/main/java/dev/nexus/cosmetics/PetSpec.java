package dev.nexus.cosmetics;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;

import java.util.Locale;

/** The mob of a pet cosmetic: type, baby, name (MiniMessage with &lt;owner&gt;), glow and an optional variant. */
public record PetSpec(EntityType entity, boolean baby, String name, boolean glow, String variant) {

    public static PetSpec parse(ConfigurationSection s) {
        if (s == null) {
            throw new IllegalArgumentException("missing 'pet' section");
        }
        String raw = s.getString("entity", "");
        EntityType type;
        try {
            type = EntityType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown entity '" + raw + "'");
        }
        Class<?> cls = type.getEntityClass();
        if (cls == null || !Mob.class.isAssignableFrom(cls) || !type.isSpawnable()) {
            throw new IllegalArgumentException("'" + type + "' is not a mob that can be a pet");
        }
        String variant = s.getString("variant", "");
        return new PetSpec(type, s.getBoolean("baby", false), s.getString("name", "<gray><owner>'s pet"),
                s.getBoolean("glow", false), variant == null ? "" : variant.trim().toUpperCase(Locale.ROOT));
    }
}
