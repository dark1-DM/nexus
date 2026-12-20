package dev.nexus.structures;

/**
 * Turns template cells into offsets from the placement corner. The mirror is applied first, then the turn, which is
 * clockwise seen from above (the same direction Bukkit's {@code StructureRotation} uses for block data).
 */
public record Transform(int rotation, boolean mirrorX, boolean mirrorZ, int sizeX, int sizeZ) {

    public Transform {
        if (rotation % 90 != 0 || rotation < 0 || rotation >= 360) {
            throw new IllegalArgumentException("rotation must be 0, 90, 180 or 270");
        }
    }

    /** Width of the footprint after the turn. */
    public int width() {
        return rotation == 90 || rotation == 270 ? sizeZ : sizeX;
    }

    /** Depth of the footprint after the turn. */
    public int depth() {
        return rotation == 90 || rotation == 270 ? sizeX : sizeZ;
    }

    /** Offset along x of the template cell (x, z). */
    public int x(int x, int z) {
        int mx = mirrorX ? sizeX - 1 - x : x;
        int mz = mirrorZ ? sizeZ - 1 - z : z;
        return switch (rotation) {
            case 90 -> sizeZ - 1 - mz;
            case 180 -> sizeX - 1 - mx;
            case 270 -> mz;
            default -> mx;
        };
    }

    /** Offset along z of the template cell (x, z). */
    public int z(int x, int z) {
        int mx = mirrorX ? sizeX - 1 - x : x;
        int mz = mirrorZ ? sizeZ - 1 - z : z;
        return switch (rotation) {
            case 90 -> mx;
            case 180 -> sizeZ - 1 - mz;
            case 270 -> sizeX - 1 - mx;
            default -> mz;
        };
    }

    /** Facing of a direction (0 north, 1 east, 2 south, 3 west) after the same mirror and turn. */
    public int facing(int facing) {
        int f = facing;
        if (mirrorZ && (f == 0 || f == 2)) {
            f = (f + 2) % 4;
        }
        if (mirrorX && (f == 1 || f == 3)) {
            f = (f + 2) % 4;
        }
        return (f + rotation / 90) % 4;
    }
}
