package dev.nexus.mines;

import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusMinesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusMines plugin;
    private MineService service;
    private PlayerMock admin;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusMines.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        admin = server.addPlayer("Ada");
        admin.addAttachment(plugin, "nexusmines.admin", true);
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    private Mine make(String id, int x, int size) {
        var sel = service.selection(admin.getUniqueId());
        sel[0] = new Location(world, x, 10, 0);
        sel[1] = new Location(world, x + size - 1, 10 + size - 1, size - 1);
        assertEquals(MineService.CreateResult.OK, service.create(admin, id, "starter", 0, 50));
        return service.mines().get(id);
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("mine"));
    }

    @Test
    void tablesLoadAndPickByWeight() {
        MineTable t = service.tables().get("starter");
        assertNotNull(t);
        assertEquals(1, t.tierOf(Material.IRON_ORE));
        assertEquals(0, t.tierOf(Material.STONE));
        Map<Material, Integer> counts = new HashMap<>();
        Random r = new Random(5);
        for (int i = 0; i < 5000; i++) {
            counts.merge(t.pick(r), 1, Integer::sum);
        }
        assertTrue(counts.get(Material.STONE) > counts.get(Material.COAL_ORE) * 4);
        assertFalse(counts.containsKey(Material.DIAMOND_ORE));
        assertTrue(t.materials().contains(Material.GOLD_ORE), "vein materials count");
    }

    @Test
    void creatingAMineFillsItInSlices() {
        Mine m = make("alpha", 0, 10);
        assertTrue(m.resetting);
        assertEquals(Material.AIR, world.getBlockAt(5, 15, 5).getType(), "nothing placed before the first tick");
        server.getScheduler().performTicks(1);
        long filled = count(m);
        assertTrue(filled > 0 && filled <= 2000, "one slice only: " + filled);
        server.getScheduler().performTicks(2);
        assertFalse(m.resetting);
        assertEquals(1000, count(m));
        assertEquals(0, m.mined);
    }

    private long count(Mine m) {
        long n = 0;
        for (int x = m.minX; x <= m.maxX; x++) {
            for (int y = m.minY; y <= m.maxY; y++) {
                for (int z = m.minZ; z <= m.maxZ; z++) {
                    if (!world.getBlockAt(x, y, z).getType().isAir()) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    @Test
    void validationRejectsBadInput() {
        var sel = service.selection(admin.getUniqueId());
        assertEquals(MineService.CreateResult.NO_SELECTION, service.create(admin, "a", "starter", 0, 50));
        sel[0] = new Location(world, 0, 0, 0);
        sel[1] = new Location(world, 3, 3, 3);
        assertEquals(MineService.CreateResult.BAD_ID, service.create(admin, "Bad Id", "starter", 0, 50));
        assertEquals(MineService.CreateResult.NO_TABLE, service.create(admin, "a", "nope", 0, 50));
        assertEquals(MineService.CreateResult.OK, service.create(admin, "a", "starter", 0, 50));
        assertEquals(MineService.CreateResult.EXISTS, service.create(admin, "a", "starter", 0, 50));
        assertEquals(MineService.CreateResult.OVERLAP, service.create(admin, "b", "starter", 0, 50));
    }

    @Test
    void ironNeedsAStonePickaxe() {
        Mine m = make("beta", 100, 6);
        server.getScheduler().performTicks(3);
        PlayerMock p = server.addPlayer("Bob");
        Block iron = world.getBlockAt(101, 11, 1);
        iron.setType(Material.IRON_ORE);
        p.getInventory().setItemInMainHand(new ItemStack(Material.WOODEN_PICKAXE));
        BlockBreakEvent weak = new BlockBreakEvent(iron, p);
        server.getPluginManager().callEvent(weak);
        assertTrue(weak.isCancelled());
        p.getInventory().setItemInMainHand(new ItemStack(Material.STONE_PICKAXE));
        BlockBreakEvent ok = new BlockBreakEvent(iron, p);
        server.getPluginManager().callEvent(ok);
        assertFalse(ok.isCancelled());
        assertEquals(1, m.mined);
    }

    @Test
    void permissionCountsAsATier() {
        make("gamma", 200, 6);
        server.getScheduler().performTicks(3);
        PlayerMock p = server.addPlayer("Cy");
        p.getInventory().setItemInMainHand(new ItemStack(Material.WOODEN_PICKAXE));
        assertEquals(0, service.tierOf(p));
        p.addAttachment(plugin, "nexusmines.tier.2", true);
        assertEquals(2, service.tierOf(p));
        p.getInventory().setItemInMainHand(new ItemStack(Material.DIAMOND_PICKAXE));
        assertEquals(3, service.tierOf(p));
    }

    @Test
    void breakingDuringAResetIsRefused() {
        make("delta", 300, 6);
        PlayerMock p = server.addPlayer("Di");
        Block b = world.getBlockAt(301, 11, 1);
        b.setType(Material.STONE);
        BlockBreakEvent e = new BlockBreakEvent(b, p);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
    }

    @Test
    void playersCannotPlaceInsideButAdminsCan() {
        make("eps", 400, 6);
        server.getScheduler().performTicks(3);
        PlayerMock p = server.addPlayer("Ed");
        Block b = world.getBlockAt(401, 11, 1);
        b.setType(Material.STONE);
        BlockPlaceEvent denied = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), new ItemStack(Material.STONE), p, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(denied);
        assertTrue(denied.isCancelled());
        BlockPlaceEvent allowed = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), new ItemStack(Material.STONE), admin, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(allowed);
        assertFalse(allowed.isCancelled());
    }

    @Test
    void resetByPercentRefillsAndClearsTheCounter() {
        Mine m = make("zeta", 500, 6);
        server.getScheduler().performTicks(3);
        m.mined = (int) (m.volume() * 0.6);
        server.getScheduler().performTicks(20 * 12);
        server.getScheduler().performTicks(5);
        assertEquals(0, m.mined);
        assertFalse(m.resetting);
        assertEquals(1, service.resets() - 1, "initial fill plus one refill");
    }

    @Test
    void playersInsideAreMovedOutBeforeABlockChanges() {
        Mine m = make("eta", 600, 8);
        server.getScheduler().performTicks(3);
        PlayerMock p = server.addPlayer("Fay");
        p.teleport(new Location(world, 603, 12, 3));
        assertTrue(m.contains(p.getLocation()));
        assertTrue(service.reset("eta"));
        assertFalse(m.contains(p.getLocation()), "ejected at the start of the reset");
        assertEquals(1, service.ejected());
        server.getScheduler().performTicks(3);
    }

    @Test
    void resettingStateIsStoredSoACrashResumes() throws Exception {
        Mine m = make("theta", 700, 6);
        assertTrue(m.resetting);
        var rows = service.store().loadAll();
        assertEquals(1, rows.size());
        assertTrue(rows.get(0).resetting, "row says resetting until the job finishes");
        server.getScheduler().performTicks(3);
        assertFalse(service.store().loadAll().get(0).resetting);
    }

    @Test
    void deleteRemovesTheRow() throws Exception {
        make("iota", 800, 6);
        server.getScheduler().performTicks(3);
        assertTrue(service.delete("iota"));
        assertEquals(0, service.store().loadAll().size());
        assertFalse(service.delete("iota"));
    }

    @Test
    void veinsAppearInsideTheArea() {
        var sel = service.selection(admin.getUniqueId());
        sel[0] = new Location(world, 900, 10, 0);
        sel[1] = new Location(world, 939, 49, 39);
        assertEquals(MineService.CreateResult.OK, service.create(admin, "big", "starter", 0, 90));
        server.getScheduler().performTicks(40);
        Mine m = service.mines().get("big");
        assertFalse(m.resetting);
        int gold = 0;
        for (int x = m.minX; x <= m.maxX; x++) {
            for (int y = m.minY; y <= m.maxY; y++) {
                for (int z = m.minZ; z <= m.maxZ; z++) {
                    if (world.getBlockAt(x, y, z).getType() == Material.GOLD_ORE) {
                        gold++;
                    }
                }
            }
        }
        assertTrue(gold > 0, "64000 blocks at 0.0008 vein chance must give a vein");
    }

    @Test
    void boostExpires() {
        assertFalse(service.boosted());
        service.boost(2.0, 5);
        assertTrue(service.boosted());
        assertEquals(2.0, service.boostMultiplier(), 1e-9);
        service.boost(1.0, 5);
        assertFalse(service.boosted());
    }
}
