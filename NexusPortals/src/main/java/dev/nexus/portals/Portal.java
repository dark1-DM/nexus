package dev.nexus.portals;

import org.bukkit.Location;

import java.util.ArrayList;
import java.util.List;

/** A box of blocks that sends players somewhere and/or runs commands. Changed on the main thread only. */
public final class Portal {

    private final String name;
    private String world;
    private int minX, minY, minZ, maxX, maxY, maxZ;
    private Destination destination = Destination.NONE;
    private String permission = "";
    private int cooldownSeconds;
    private int warmupSeconds;
    private boolean safeCheck = true;
    private boolean enabled = true;
    private String particle = "PORTAL";
    private String sound = "";
    private String message = "";
    private final List<String> commands = new ArrayList<>();

    public Portal(String name, String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.name = name;
        bounds(world, x1, y1, z1, x2, y2, z2);
    }

    public void bounds(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.world = world;
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
    }

    public boolean contains(String world, int x, int y, int z) {
        return this.world.equals(world) && x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(Location l) {
        return l.getWorld() != null && contains(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    public long volume() {
        return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }

    public String name() {
        return name;
    }

    public String world() {
        return world;
    }

    public int minX() {
        return minX;
    }

    public int minY() {
        return minY;
    }

    public int minZ() {
        return minZ;
    }

    public int maxX() {
        return maxX;
    }

    public int maxY() {
        return maxY;
    }

    public int maxZ() {
        return maxZ;
    }

    public Destination destination() {
        return destination;
    }

    public void destination(Destination destination) {
        this.destination = destination == null ? Destination.NONE : destination;
    }

    public String permission() {
        return permission;
    }

    public void permission(String permission) {
        this.permission = permission == null ? "" : permission;
    }

    public int cooldownSeconds() {
        return cooldownSeconds;
    }

    public void cooldownSeconds(int seconds) {
        this.cooldownSeconds = Math.max(0, seconds);
    }

    public int warmupSeconds() {
        return warmupSeconds;
    }

    public void warmupSeconds(int seconds) {
        this.warmupSeconds = Math.max(0, seconds);
    }

    public boolean safeCheck() {
        return safeCheck;
    }

    public void safeCheck(boolean safeCheck) {
        this.safeCheck = safeCheck;
    }

    public boolean enabled() {
        return enabled;
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** A Bukkit particle name, or empty for none. */
    public String particle() {
        return particle;
    }

    public void particle(String particle) {
        this.particle = particle == null ? "" : particle;
    }

    /** A named Nexus sound (config sounds) or a Bukkit sound key; empty for none. */
    public String sound() {
        return sound;
    }

    public void sound(String sound) {
        this.sound = sound == null ? "" : sound;
    }

    public String message() {
        return message;
    }

    public void message(String message) {
        this.message = message == null ? "" : message;
    }

    /** Lines like {@code [console] give %player% bread} or {@code [player] spawn}. */
    public List<String> commands() {
        return commands;
    }
}
