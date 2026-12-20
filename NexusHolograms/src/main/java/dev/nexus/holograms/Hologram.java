package dev.nexus.holograms;

import dev.nexus.core.util.StoredLocation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A named hologram. Mutated on the main thread only; the service saves it after every change. The location is the
 * position of the top line, further lines hang below it.
 */
public final class Hologram {

    private final String name;
    private StoredLocation location;
    private final List<Line> lines = new ArrayList<>();
    private boolean enabled = true;
    private String permission = "";
    /** Ticks between text refreshes; 0 means the text is only drawn when it changes through the editor. */
    private int updateTicks;
    /** When true every viewer gets their own copy so placeholders resolve for that viewer. */
    private boolean personal;
    private double viewDistance = 48;
    private boolean shadow = true;
    private float scale = 1f;
    /** ARGB background; 0 is fully transparent, -1 keeps the client default. */
    private int background;
    private final Set<UUID> hiddenFor = new LinkedHashSet<>();

    public Hologram(String name, StoredLocation location) {
        this.name = name;
        this.location = location;
    }

    public String name() {
        return name;
    }

    public StoredLocation location() {
        return location;
    }

    public void location(StoredLocation location) {
        this.location = location;
    }

    public List<Line> lines() {
        return lines;
    }

    public boolean enabled() {
        return enabled;
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String permission() {
        return permission;
    }

    public void permission(String permission) {
        this.permission = permission == null ? "" : permission;
    }

    public int updateTicks() {
        return updateTicks;
    }

    public void updateTicks(int ticks) {
        this.updateTicks = Math.max(0, ticks);
    }

    public boolean personal() {
        return personal;
    }

    public void personal(boolean personal) {
        this.personal = personal;
    }

    public double viewDistance() {
        return viewDistance;
    }

    public void viewDistance(double distance) {
        this.viewDistance = Math.max(4, Math.min(256, distance));
    }

    public boolean shadow() {
        return shadow;
    }

    public void shadow(boolean shadow) {
        this.shadow = shadow;
    }

    public float scale() {
        return scale;
    }

    public void scale(float scale) {
        this.scale = Math.max(0.2f, Math.min(8f, scale));
    }

    public int background() {
        return background;
    }

    public void background(int argb) {
        this.background = argb;
    }

    public Set<UUID> hiddenFor() {
        return hiddenFor;
    }

    /** True when who can see it depends on the viewer (permission, hidden list or personal text). */
    public boolean restricted() {
        return personal || !permission.isEmpty() || !hiddenFor.isEmpty();
    }
}
