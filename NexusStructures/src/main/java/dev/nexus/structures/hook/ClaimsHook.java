package dev.nexus.structures.hook;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimService;
import org.bukkit.Bukkit;
import org.bukkit.World;

public final class ClaimsHook implements LandCheck {

    private final ClaimService claims;

    public ClaimsHook() {
        this.claims = Bukkit.getPluginManager().getPlugin("NexusClaims") instanceof dev.nexus.claims.NexusClaims nc ? nc.claims() : null;
    }

    public boolean available() {
        return claims != null;
    }

    @Override
    public String claimIn(World world, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
        if (claims == null) {
            return null;
        }
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                Claim c = claims.claimAt(new ChunkPos(world.getName(), cx, cz));
                if (c != null) {
                    return c.name() == null || c.name().isBlank() ? c.id() : c.name();
                }
            }
        }
        return null;
    }
}
