package dev.nexus.claims;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Particle;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Values from NexusClaims' config.yml. */
public record ClaimSettings(int defaultChunkLimit, int defaultClaimLimit, double costPerChunk, double refundPercent,
                            Set<String> disabledWorlds, int bufferChunks, Map<ClaimFlag, Boolean> defaultFlags,
                            Set<ClaimFlag> playerFlags, boolean enterMessages, Particle borderParticle,
                            int showSeconds, int maxNameLength, int mapRadius) {

    public static ClaimSettings from(ConfigFile c) {
        Set<String> worlds = new HashSet<>();
        c.getStringList("claims.disabled-worlds").forEach(w -> worlds.add(w.toLowerCase(Locale.ROOT)));
        Map<ClaimFlag, Boolean> defaults = new EnumMap<>(ClaimFlag.class);
        Set<ClaimFlag> editable = new HashSet<>();
        for (ClaimFlag f : ClaimFlag.values()) {
            defaults.put(f, c.getBoolean("flags.defaults." + f.id(), false));
        }
        for (String s : c.getStringList("flags.player-editable")) {
            ClaimFlag f = ClaimFlag.parse(s);
            if (f != null) {
                editable.add(f);
            }
        }
        Particle particle;
        try {
            particle = Particle.valueOf(c.getString("visuals.particle", "HAPPY_VILLAGER").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            particle = Particle.HAPPY_VILLAGER;
        }
        return new ClaimSettings(
                Math.max(0, c.getInt("claims.default-chunk-limit", 64)),
                Math.max(0, c.getInt("claims.default-claim-limit", 3)),
                Math.max(0, c.getDouble("claims.cost-per-chunk", 0)),
                Math.max(0, Math.min(100, c.getDouble("claims.refund-percent", 50))),
                worlds,
                Math.max(0, c.getInt("claims.buffer-chunks", 0)),
                defaults, editable,
                c.getBoolean("visuals.enter-leave-messages", true),
                particle,
                Math.max(1, c.getInt("visuals.show-seconds", 15)),
                Math.max(3, c.getInt("claims.max-name-length", 24)),
                Math.max(1, Math.min(4, c.getInt("menu.map-radius", 4))));
    }

    public boolean isWorldDisabled(String world) {
        return disabledWorlds.contains(world.toLowerCase(Locale.ROOT));
    }
}
