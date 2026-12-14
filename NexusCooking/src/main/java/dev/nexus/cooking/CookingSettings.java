package dev.nexus.cooking;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.EnumMap;
import java.util.Map;

public record CookingSettings(int maxContents, int buffCap, int buffCooldownSeconds, int stationsPerPlayer, double qualityNoise, Map<Station.Kind, Material> blocks, boolean showHiddenHints) {

    public static CookingSettings from(ConfigFile c) {
        Map<Station.Kind, Material> blocks = new EnumMap<>(Station.Kind.class);
        blocks.put(Station.Kind.POT, mat(c, "stations.pot", Material.CAULDRON));
        blocks.put(Station.Kind.GRILL, mat(c, "stations.grill", Material.CAMPFIRE));
        blocks.put(Station.Kind.BOARD, mat(c, "stations.board", Material.STONECUTTER));
        return new CookingSettings(Math.max(2, Math.min(27, c.getInt("stations.max-items", 8))), Math.max(1, c.getInt("buffs.cap", 2)), Math.max(0, c.getInt("buffs.cooldown-seconds", 30)),
                Math.max(1, c.getInt("limits.stations-per-player", 6)), Math.max(0, c.getDouble("quality.noise", 0.6)), blocks, c.getBoolean("recipes.show-hidden-hints", true));
    }

    private static Material mat(ConfigFile c, String path, Material def) {
        Material m = Material.matchMaterial(c.getString(path, def.name()));
        return m == null || !m.isBlock() ? def : m;
    }
}
