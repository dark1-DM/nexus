package dev.nexus.essentials;

import dev.nexus.claims.NexusClaims;
import org.bukkit.plugin.Plugin;

/** Keeps /rtp out of claimed land. Only loaded when NexusClaims is running. */
final class ClaimsHook {

    private ClaimsHook() {
    }

    static void install(NexusEssentials plugin, RtpService rtp) {
        Plugin claims = plugin.getServer().getPluginManager().getPlugin("NexusClaims");
        if (claims instanceof NexusClaims nexusClaims) {
            rtp.addExclusion(location -> nexusClaims.claims().claimAt(location) != null);
        }
    }
}
