package dev.nexus.bosses;

import dev.nexus.party.NexusParty;
import dev.nexus.party.Party;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.function.Function;

/** Tells which players share a NexusParty party. Only created when NexusParty is running. */
final class PartyHook {

    private PartyHook() {
    }

    static Function<UUID, UUID> lookup(Plugin host) {
        if (!(host.getServer().getPluginManager().getPlugin("NexusParty") instanceof NexusParty party) || !party.isEnabled()) {
            return null;
        }
        return id -> party.parties().partyOf(id).map(Party::id).orElse(null);
    }
}
