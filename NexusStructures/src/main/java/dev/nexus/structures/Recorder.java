package dev.nexus.structures;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Reads a box of the world into a template, a few thousand blocks per tick. Container contents, signs' text and anything else
 * that lives in a block entity is not recorded; containers become loot points instead.
 */
public final class Recorder {

    public record Result(boolean ok, String reason, int blocks, int lootPoints, int skipped) {
        static Result fail(String reason) {
            return new Result(false, reason, 0, 0, 0);
        }
    }

    private static final Set<Material> CONTAINERS = EnumSet.of(Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL);

    private final Plugin plugin;
    private final StructureService service;

    public Recorder(Plugin plugin, StructureService service) {
        this.plugin = plugin;
        this.service = service;
    }

    public CompletableFuture<Result> record(String id, Location a, Location b, UUID by, String displayName) {
        CompletableFuture<Result> out = new CompletableFuture<>();
        if (!TemplateLibrary.ID.matcher(id).matches()) {
            out.complete(Result.fail("bad-id"));
            return out;
        }
        World world = a.getWorld();
        if (world == null || b.getWorld() == null || !world.equals(b.getWorld())) {
            out.complete(Result.fail("different-worlds"));
            return out;
        }
        int minX = Math.min(a.getBlockX(), b.getBlockX());
        int minY = Math.max(world.getMinHeight(), Math.min(a.getBlockY(), b.getBlockY()));
        int minZ = Math.min(a.getBlockZ(), b.getBlockZ());
        int sx = Math.abs(a.getBlockX() - b.getBlockX()) + 1;
        int sy = Math.min(world.getMaxHeight() - minY, Math.abs(a.getBlockY() - b.getBlockY()) + 1);
        int sz = Math.abs(a.getBlockZ() - b.getBlockZ()) + 1;
        long volume = (long) sx * sy * sz;
        if (volume > service.settings().maxVolume() || sx > 65535 || sy > 65535 || sz > 65535) {
            out.complete(Result.fail("too-big"));
            return out;
        }
        Template.Builder builder = new Template.Builder(sx, sy, sz);
        List<TemplateMeta.LootPoint> loot = new ArrayList<>();
        int budget = service.settings().blocksPerTick();
        int[] cursor = {0};
        int[] skipped = {0};
        int total = (int) volume;
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            int n = 0;
            while (cursor[0] < total && n < budget) {
                int i = cursor[0]++;
                n++;
                int x = i % sx;
                int z = (i / sx) % sz;
                int y = i / (sx * sz);
                Block block = world.getBlockAt(minX + x, minY + y, minZ + z);
                Material m = block.getType();
                if (service.settings().denied().contains(m)) {
                    skipped[0]++;
                    builder.set(x, y, z, "minecraft:air");
                    continue;
                }
                BlockData data = block.getBlockData();
                if (CONTAINERS.contains(m)) {
                    loot.add(new TemplateMeta.LootPoint(x, y, z, ""));
                }
                builder.set(x, y, z, data.getAsString());
            }
            if (cursor[0] < total) {
                return;
            }
            task.cancel();
            try {
                Template t = builder.build();
                TemplateMeta base = TemplateMeta.defaults(id);
                TemplateMeta meta = new TemplateMeta(displayName == null || displayName.isBlank() ? id : displayName, base.description(), base.category(),
                        base.icon(), false, base.groundOffset(), base.natural(), base.protect(), base.greeting(), base.farewell(), base.regenMinutes(),
                        loot, List.of(), List.of(), List.of());
                TemplateLibrary.Loaded l = service.templates().save(id, t, meta);
                service.store().saveTemplate(new StructureStore.TemplateRow(id, meta.name(), sx, sy, sz, t.solidCount(), l.hash(),
                        by == null ? "" : by.toString(), System.currentTimeMillis()));
                out.complete(new Result(true, "", t.solidCount(), loot.size(), skipped[0]));
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Could not save template " + id + ": " + e.getMessage());
                out.complete(Result.fail("io"));
            }
        }, 1L, 1L);
        return out;
    }
}
