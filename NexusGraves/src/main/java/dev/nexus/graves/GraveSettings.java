package dev.nexus.graves;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.List;

/** Values from config.yml. */
public record GraveSettings(long ownerOnlySeconds, long expireSeconds, int maxGraves, boolean pvpGraves, boolean killerAccess, boolean dropOnExpire,
                            Material marker, boolean label, int searchRadius, double openDistance, List<String> disabledWorlds) {

    public static GraveSettings from(ConfigFile f) {
        Material marker = Material.matchMaterial(f.getString("marker", "MOSSY_STONE_BRICK_WALL"));
        if (marker == null || !marker.isBlock() || !marker.isSolid()) {
            marker = Material.MOSSY_STONE_BRICK_WALL;
        }
        long ownerOnly = Math.max(0, f.getLong("owner-only-seconds", 300));
        long expire = Math.max(ownerOnly + 1, f.getLong("expire-seconds", 1800));
        return new GraveSettings(ownerOnly, expire, Math.max(1, f.getInt("max-graves", 5)), f.getBoolean("pvp-graves", true),
                f.getBoolean("killer-access", false), "drop".equalsIgnoreCase(f.getString("on-expire", "drop")), marker, f.getBoolean("label", true),
                Math.max(1, Math.min(8, f.getInt("search-radius", 4))), Math.max(2, f.getDouble("open-distance", 6)),
                f.getStringList("disabled-worlds"));
    }
}
