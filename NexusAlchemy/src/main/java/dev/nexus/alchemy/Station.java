package dev.nexus.alchemy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A placed cauldron or aging barrel and what is in it. */
public final class Station {

    public enum Kind { CAULDRON, BARREL }

    public enum State { IDLE, BREWING, READY, AGING, DONE }

    public final long id;
    public final String world;
    public final int x;
    public final int y;
    public final int z;
    public final Kind kind;
    public final UUID owner;
    public State state;
    public String recipe;
    public int quality;
    public int outputs;
    public long readyAt;
    public final List<String> contents = new ArrayList<>();
    public String payload;

    public Station(long id, String world, int x, int y, int z, Kind kind, UUID owner, State state) {
        this.id = id;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.kind = kind;
        this.owner = owner;
        this.state = state;
        this.recipe = "";
        this.payload = "";
    }

    public String key() {
        return key(world, x, y, z);
    }

    public static String key(String world, int x, int y, int z) {
        return world + ':' + x + ':' + y + ':' + z;
    }
}
