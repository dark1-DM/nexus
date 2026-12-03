package dev.nexus.core.audit;

import java.util.UUID;

/**
 * One logged administrative action.
 *
 * @param id        row id
 * @param time      epoch millis
 * @param actor     UUID of the player who acted, or null for the console
 * @param actorName player name or "CONSOLE"
 * @param plugin    plugin that recorded it, e.g. NexusHomes
 * @param action    short action id, e.g. {@code balance.set}
 * @param target    what was acted on (player name, warp name, ...), may be empty
 * @param details   free text, may be empty
 */
public record AuditEntry(long id, long time, UUID actor, String actorName, String plugin, String action,
                         String target, String details) {
}
