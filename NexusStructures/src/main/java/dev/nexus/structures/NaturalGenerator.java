package dev.nexus.structures;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Puts structures into newly generated chunks. Whether a chunk gets one, which template, how it is turned and where it
 * sits all come from the world seed and the chunk position, so the choice does not depend on who explores first. Chunks that
 * already existed are never touched.
 */
public final class NaturalGenerator implements Listener {

    private final Plugin plugin;
    private final StructureService service;
    private long windowStart;
    private int windowCount;
    private long decided;
    private long placed;
    private long refused;

    public NaturalGenerator(Plugin plugin, StructureService service) {
        this.plugin = plugin;
        this.service = service;
    }

    public long decided() {
        return decided;
    }

    public long placed() {
        return placed;
    }

    public long refused() {
        return refused;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunk(ChunkLoadEvent event) {
        StructureSettings s = service.settings();
        if (!event.isNewChunk() || !s.naturalEnabled()) {
            return;
        }
        World world = event.getWorld();
        if (!s.naturalWorlds().contains(world.getName())) {
            return;
        }
        Chunk chunk = event.getChunk();
        // The ground is read after generation has finished with the chunk.
        Bukkit.getScheduler().runTask(plugin, () -> consider(world, chunk.getX(), chunk.getZ()));
    }

    /** The decision for one chunk; public so tests and the {@code /structure natural} command can ask it directly. */
    public Decision decide(World world, int cx, int cz) {
        StructureSettings s = service.settings();
        long seed = world.getSeed() ^ (cx * 341873128712L) ^ (cz * 132897987541L);
        Random random = new Random(seed);
        int centerX = cx * 16 + 8;
        int centerZ = cz * 16 + 8;
        Location spawn = world.getSpawnLocation();
        double fromSpawn = Math.hypot(centerX - spawn.getX(), centerZ - spawn.getZ());
        String biome = biomeKey(world, centerX, world.getHighestBlockYAt(centerX, centerZ), centerZ);
        List<TemplateLibrary.Loaded> candidates = new ArrayList<>();
        for (TemplateLibrary.Loaded l : service.templates().all()) {
            TemplateMeta.Natural n = l.meta().natural();
            if (!n.enabled() || n.chance() <= 0) {
                continue;
            }
            if (!n.worlds().isEmpty() && !n.worlds().contains(world.getName())) {
                continue;
            }
            if (!n.biomes().isEmpty() && !n.biomes().contains(biome)) {
                continue;
            }
            if (fromSpawn < n.minSpawnDistance() || (n.maxSpawnDistance() > 0 && fromSpawn > n.maxSpawnDistance())) {
                continue;
            }
            candidates.add(l);
        }
        for (TemplateLibrary.Loaded l : candidates) {
            TemplateMeta.Natural n = l.meta().natural();
            double roll = random.nextDouble();
            int rotation = random.nextInt(4) * 90;
            int mirror = random.nextInt(4);
            if (roll >= n.chance() * n.weight()) {
                continue;
            }
            return new Decision(l, rotation, mirror, centerX, centerZ, null);
        }
        return new Decision(null, 0, 0, centerX, centerZ, candidates.isEmpty() ? "no-candidates" : "no-roll");
    }

    public record Decision(TemplateLibrary.Loaded template, int rotation, int mirror, int x, int z, String reason) {
        public boolean chosen() {
            return template != null;
        }
    }

    private void consider(World world, int cx, int cz) {
        StructureSettings s = service.settings();
        Decision d = decide(world, cx, cz);
        if (!d.chosen()) {
            return;
        }
        decided++;
        long now = System.currentTimeMillis();
        if (now - windowStart > 60_000) {
            windowStart = now;
            windowCount = 0;
        }
        if (windowCount >= s.naturalAttemptsPerMinute()) {
            refused++;
            return;
        }
        TemplateLibrary.Loaded l = d.template();
        TemplateMeta.Natural n = l.meta().natural();
        for (Placement p : service.placements()) {
            if (!p.world().equals(world.getName())) {
                continue;
            }
            double dist = Math.hypot(p.x() + p.width() / 2.0 - d.x(), p.z() + p.depth() / 2.0 - d.z());
            if (dist < s.naturalMinSpacing() || (p.template().equals(l.id()) && dist < n.spacing())) {
                refused++;
                return;
            }
        }
        Transform t = new Transform(d.rotation(), (d.mirror() & 1) != 0, (d.mirror() & 2) != 0, l.template().sizeX(), l.template().sizeZ());
        int reach = Math.max(1, Math.min(7, Math.min(t.width(), t.depth()) / 2));
        int[][] samples = {{0, 0}, {reach, 0}, {-reach, 0}, {0, reach}, {0, -reach}};
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int[] o : samples) {
            int x = d.x() + o[0];
            int z = d.z() + o[1];
            int y = world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
            Material top = world.getBlockAt(x, y, z).getType();
            if (top == Material.WATER || top == Material.LAVA || top == Material.ICE || top == Material.BLUE_ICE) {
                refused++;
                return;
            }
            min = Math.min(min, y);
            max = Math.max(max, y);
        }
        if (max - min > n.maxSlope()) {
            refused++;
            return;
        }
        windowCount++;
        Location at = new Location(world, d.x(), min + 1, d.z());
        service.place(l.id(), at, new PlaceOptions(d.rotation(), d.mirror(), true, false, "natural", null, true)).thenAccept(r -> {
            if (r.ok()) {
                placed++;
            } else {
                refused++;
            }
        });
    }

    @SuppressWarnings("deprecation")
    static String biomeKey(World world, int x, int y, int z) {
        String key = world.getBiome(x, y, z).getKey().getKey();
        return key.toLowerCase(Locale.ROOT);
    }
}
