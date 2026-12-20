package dev.nexus.dungeons;

import java.util.List;
import java.util.UUID;

/** The part of a NexusParty party that dungeons need, so that this class loads without NexusParty. */
public record PartyView(UUID leader, List<UUID> members) {
}
