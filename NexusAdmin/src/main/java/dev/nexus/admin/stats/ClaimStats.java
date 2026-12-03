package dev.nexus.admin.stats;

import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;

import java.util.Map;

/** Number of claims, claimed chunks and server claims. */
public final class ClaimStats implements StatSource {

    private final NexusClaims claims;

    public ClaimStats(org.bukkit.plugin.Plugin plugin) {
        this.claims = (NexusClaims) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        int count = 0;
        long chunks = 0;
        int server = 0;
        for (Claim c : claims.claims().all()) {
            count++;
            chunks += c.chunks().size();
            if (c.isServerClaim()) {
                server++;
            }
        }
        out.put("claims", String.valueOf(count));
        out.put("claim_chunks", String.valueOf(chunks));
        out.put("server_claims", String.valueOf(server));
    }
}
