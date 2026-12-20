package dev.nexus.structures;

import java.util.UUID;

/**
 * How to place a template.
 *
 * @param rotation 0, 90, 180 or 270 degrees clockwise, or -1 to pick one at random
 * @param mirror   0 none, 1 flip east-west, 2 flip north-south, 3 both, -1 random
 * @param centered the given location is the middle of the footprint instead of its minimum corner
 * @param force    place even over regions and tile entities (claimed land is never forced)
 * @param source   command, natural, api, regen
 */
public record PlaceOptions(int rotation, int mirror, boolean centered, boolean force, String source, UUID placedBy, boolean applyMeta) {

    public static PlaceOptions defaults() {
        return new PlaceOptions(0, 0, false, false, "api", null, true);
    }

    public PlaceOptions rotated(int degrees) {
        return new PlaceOptions(degrees, mirror, centered, force, source, placedBy, applyMeta);
    }

    public PlaceOptions mirrored(int mirror) {
        return new PlaceOptions(rotation, mirror, centered, force, source, placedBy, applyMeta);
    }

    public PlaceOptions centered(boolean value) {
        return new PlaceOptions(rotation, mirror, value, force, source, placedBy, applyMeta);
    }

    public PlaceOptions forced(boolean value) {
        return new PlaceOptions(rotation, mirror, centered, value, source, placedBy, applyMeta);
    }

    public PlaceOptions from(String newSource, UUID who) {
        return new PlaceOptions(rotation, mirror, centered, force, newSource, who, applyMeta);
    }
}
