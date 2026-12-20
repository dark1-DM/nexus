package dev.nexus.graves;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One grave. Items and experience are only changed on the main thread, through {@link GraveService}. */
public final class Grave {

    private final String ref;
    private final UUID owner;
    private final String ownerName;
    private final UUID killer;
    private final String world;
    private final int x;
    private final int y;
    private final int z;
    private final long createdAt;
    private final long ownerUntil;
    private final long expiresAt;
    private List<ItemStack> items;
    private int xp;

    public Grave(String ref, UUID owner, String ownerName, UUID killer, String world, int x, int y, int z, int xp, List<ItemStack> items,
                 long createdAt, long ownerUntil, long expiresAt) {
        this.ref = ref;
        this.owner = owner;
        this.ownerName = ownerName;
        this.killer = killer;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.xp = xp;
        this.items = new ArrayList<>(items);
        this.createdAt = createdAt;
        this.ownerUntil = ownerUntil;
        this.expiresAt = expiresAt;
    }

    public String ref() {
        return ref;
    }

    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
    }

    /** The player who killed the owner, or null. */
    public UUID killer() {
        return killer;
    }

    public String worldName() {
        return world;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    public int xp() {
        return xp;
    }

    public List<ItemStack> items() {
        return items;
    }

    public long createdAt() {
        return createdAt;
    }

    public long ownerUntil() {
        return ownerUntil;
    }

    public long expiresAt() {
        return expiresAt;
    }

    void contents(List<ItemStack> remaining, int xpLeft) {
        this.items = new ArrayList<>(remaining);
        this.xp = xpLeft;
    }

    public boolean isEmpty() {
        return items.isEmpty() && xp <= 0;
    }

    public Location location(World w) {
        return new Location(w, x, y, z);
    }

    /** Key of the grave block, unique across worlds. */
    public String blockKey() {
        return blockKey(world, x, y, z);
    }

    public static String blockKey(String world, int x, int y, int z) {
        return world + ':' + x + ':' + y + ':' + z;
    }

    public long chunkKey() {
        return chunkKey(x >> 4, z >> 4);
    }

    public static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }
}
