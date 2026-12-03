package dev.nexus.core.progress;

import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Arrays;

/**
 * Remembers which blocks players placed, stored in each chunk's persistent data (so it survives restarts and costs
 * no memory for unloaded chunks). Positions are packed into one int each; at most {@code maxPerChunk} are kept per
 * chunk (oldest dropped first).
 */
public final class PlacedBlockTracker {

    private final NamespacedKey key;
    private volatile int maxPerChunk = 4096;
    private volatile boolean enabled = true;

    public PlacedBlockTracker(Plugin plugin) {
        this.key = new NamespacedKey(plugin, "placed_blocks");
    }

    public void configure(boolean enabled, int maxPerChunk) {
        this.enabled = enabled;
        this.maxPerChunk = Math.max(16, maxPerChunk);
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** x and z within the chunk (4 bits each), y offset by 2048 (12 bits). */
    static int pack(Block block) {
        return ((block.getY() + 2048) & 0xFFF) << 8 | (block.getX() & 15) << 4 | (block.getZ() & 15);
    }

    public void markPlaced(Block block) {
        if (!enabled) {
            return;
        }
        Chunk chunk = block.getChunk();
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        int[] current = pdc.getOrDefault(key, PersistentDataType.INTEGER_ARRAY, new int[0]);
        int packed = pack(block);
        for (int v : current) {
            if (v == packed) {
                return;
            }
        }
        int[] next;
        if (current.length >= maxPerChunk) {
            next = Arrays.copyOfRange(current, current.length - maxPerChunk + 1, current.length + 1);
            next[next.length - 1] = packed;
        } else {
            next = Arrays.copyOf(current, current.length + 1);
            next[current.length] = packed;
        }
        pdc.set(key, PersistentDataType.INTEGER_ARRAY, next);
    }

    /** True when the block had been placed by a player; also forgets it (the block is being broken). */
    public boolean consume(Block block) {
        if (!enabled) {
            return false;
        }
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        int[] current = pdc.get(key, PersistentDataType.INTEGER_ARRAY);
        if (current == null) {
            return false;
        }
        int packed = pack(block);
        for (int i = 0; i < current.length; i++) {
            if (current[i] == packed) {
                int[] next = new int[current.length - 1];
                System.arraycopy(current, 0, next, 0, i);
                System.arraycopy(current, i + 1, next, i, current.length - i - 1);
                if (next.length == 0) {
                    pdc.remove(key);
                } else {
                    pdc.set(key, PersistentDataType.INTEGER_ARRAY, next);
                }
                return true;
            }
        }
        return false;
    }

    /** True when the block had been placed by a player (does not forget it). */
    public boolean isPlaced(Block block) {
        if (!enabled) {
            return false;
        }
        int[] current = block.getChunk().getPersistentDataContainer().get(key, PersistentDataType.INTEGER_ARRAY);
        if (current == null) {
            return false;
        }
        int packed = pack(block);
        for (int v : current) {
            if (v == packed) {
                return true;
            }
        }
        return false;
    }
}
