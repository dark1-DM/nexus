package dev.nexus.cooking;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A placed pot, grill or cutting board and what is on it. */
public final class Station {

    public enum Kind { POT, GRILL, BOARD }

    public enum State { IDLE, COOKING, READY }

    public final long id;
    public final String world;
    public final int x;
    public final int y;
    public final int z;
    public final Kind kind;
    public final UUID owner;
    public State state = State.IDLE;
    public String recipe = "";
    public int quality;
    public int outputs;
    public long readyAt;
    public boolean feast;
    public final List<String> contents = new ArrayList<>();

    public Station(long id, String world, int x, int y, int z, Kind kind, UUID owner) {
        this.id = id;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.kind = kind;
        this.owner = owner;
    }

    public String key() {
        return key(world, x, y, z);
    }

    public static String key(String world, int x, int y, int z) {
        return world + ':' + x + ':' + y + ':' + z;
    }
}
