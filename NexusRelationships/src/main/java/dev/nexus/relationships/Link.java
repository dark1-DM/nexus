package dev.nexus.relationships;

import java.util.UUID;

/** Two partners. {@code homeOwner} and {@code homeName} name the home (from NexusHomes) they share, or are null. */
public record Link(String id, UUID a, String aName, UUID b, String bName, long since, UUID homeOwner, String homeName) {

    public boolean has(UUID player) {
        return a.equals(player) || b.equals(player);
    }

    public UUID other(UUID player) {
        return a.equals(player) ? b : a;
    }

    public String otherName(UUID player) {
        return a.equals(player) ? bName : aName;
    }

    public Link withHome(UUID owner, String name) {
        return new Link(id, a, aName, b, bName, since, owner, name);
    }
}
