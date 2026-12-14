package dev.nexus.duels;

import dev.nexus.core.util.StoredLocation;

/** A fighting place: two start points and where spectators stand. */
public record Arena(String id, String name, StoredLocation first, StoredLocation second, StoredLocation spectate) {

    public boolean complete() {
        return first != null && second != null && spectate != null && first.isWorldLoaded() && second.isWorldLoaded() && spectate.isWorldLoaded();
    }
}
