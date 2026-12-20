package dev.nexus.dungeons;

import dev.nexus.party.NexusParty;
import dev.nexus.party.Party;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.function.Function;

/** Reads parties from NexusParty. Only touched when NexusParty is running. */
final class PartyLink {

    private PartyLink() {
    }

    static Function<UUID, PartyView> lookup(Plugin host) {
        if (!(host.getServer().getPluginManager().getPlugin("NexusParty") instanceof NexusParty party) || !party.isEnabled()) {
            return null;
        }
        return id -> party.parties().partyOf(id).map(p -> new PartyView(p.leader(), p.members().stream().map(Party.Member::id).toList())).orElse(null);
    }
}
