package dev.nexus.core.teleport;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

/** Basic checks that a destination will not immediately hurt the player. */
public final class SafeLocation {

    private SafeLocation() {
    }

    public static boolean isSafe(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return false;
        }
        int y = location.getBlockY();
        if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 1) {
            return false;
        }
        Block feet = location.getBlock();
        Block head = feet.getRelative(0, 1, 0);
        Block ground = feet.getRelative(0, -1, 0);
        if (!isPassable(feet) || !isPassable(head)) {
            return false;
        }
        if (isHazard(feet.getType()) || isHazard(head.getType()) || isHazard(ground.getType())) {
            return false;
        }
        // Allow standing on anything solid, or in water; refuse long drops.
        if (ground.getType().isSolid() || feet.getType() == Material.WATER) {
            return true;
        }
        for (int i = 2; i <= 4; i++) {
            Block below = feet.getRelative(0, -i, 0);
            if (isHazard(below.getType())) {
                return false;
            }
            if (below.getType().isSolid() || below.getType() == Material.WATER) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPassable(Block block) {
        Material type = block.getType();
        return !type.isSolid() && type != Material.LAVA;
    }

    private static boolean isHazard(Material type) {
        return type == Material.LAVA || type == Material.FIRE || type == Material.SOUL_FIRE
                || type == Material.MAGMA_BLOCK || type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE
                || type == Material.CACTUS || type == Material.SWEET_BERRY_BUSH || type == Material.POWDER_SNOW
                || type == Material.WITHER_ROSE;
    }
}
