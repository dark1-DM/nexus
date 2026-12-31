package dev.nexus.claims;

import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import static org.junit.jupiter.api.Assertions.*;

class EasyClaimTest {

    private ServerMock server;
    private WorldMock world;
    private NexusClaims plugin;
    private TestEconomy economy;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        NexusCore core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusClaims.class);
        set("claims.cost-per-chunk", 0);
        set("upkeep.enabled", false);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        player = server.addPlayer("Anna");
        player.teleport(at(0, 0));
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void set(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
    }

    private Location at(int chunkX, int chunkZ) {
        return new Location(world, (chunkX << 4) + 8, 5, (chunkZ << 4) + 8);
    }

    private Claim claim(int x, int z) {
        return plugin.claims().claimAt(new ChunkPos("world", x, z));
    }

    private ItemStack tool() {
        player.performCommand("claim tool");
        for (ItemStack item : player.getInventory().getContents()) {
            if (plugin.easyClaim().isTool(item)) {
                return item;
            }
        }
        return fail("no claim tool given");
    }

    private PlayerInteractEvent use(ItemStack item, int chunkX, int chunkZ) {
        var event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, at(chunkX, chunkZ).getBlock(), BlockFace.UP,
                EquipmentSlot.HAND);
        server.getPluginManager().callEvent(event);
        return event;
    }

    private void walk(int fromX, int toX) {
        Location to = at(toX, 0);
        server.getPluginManager().callEvent(new PlayerMoveEvent(player, at(fromX, 0), to));
        player.teleport(to);
    }

    @Test
    void theToolClaimsTheClickedChunkAndIsGivenOnce() {
        ItemStack tool = tool();
        player.performCommand("claim tool");
        int tools = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            tools += plugin.easyClaim().isTool(item) ? item.getAmount() : 0;
        }
        assertEquals(1, tools);
        assertEquals(org.bukkit.event.Event.Result.DENY, use(tool, 2, 3).useItemInHand());
        assertNotNull(claim(2, 3));
        use(new ItemStack(Material.STICK), 5, 5);
        assertNull(claim(5, 5), "a plain stick claims nothing");
    }

    @Test
    void aPaidChunkNeedsASecondClick() {
        set("claims.cost-per-chunk", 100);
        economy.deposit(player, 1000);
        ItemStack tool = tool();
        use(tool, 0, 0);
        assertNull(claim(0, 0));
        assertEquals(1000, economy.getBalance(player), 0.001);
        use(tool, 1, 0); // another chunk starts over
        assertNull(claim(1, 0));
        use(tool, 1, 0);
        assertNotNull(claim(1, 0));
        assertEquals(900, economy.getBalance(player), 0.001);
    }

    @Test
    void radiusClaimsAllOrNothing() {
        player.performCommand("claim radius 1");
        assertNull(claim(0, 0), "without confirm it only previews");
        player.performCommand("claim radius 1 confirm");
        assertEquals(9, plugin.claims().chunkCount(player.getUniqueId()));
        player.performCommand("claim radius 4 confirm"); // over the maximum
        assertEquals(9, plugin.claims().chunkCount(player.getUniqueId()));

        PlayerMock other = server.addPlayer("Bob");
        other.teleport(at(20, 0));
        other.performCommand("claim");
        player.teleport(at(18, 0)); // the square would reach Bob's chunk
        player.performCommand("claim radius 2 confirm");
        assertEquals(9, plugin.claims().chunkCount(player.getUniqueId()));
    }

    @Test
    void autoClaimOnlyGrowsOwnLand() {
        player.performCommand("claim auto");
        assertNotNull(claim(0, 0), "the chunk it is switched on in");
        walk(0, 1);
        assertNotNull(claim(1, 0));
        walk(1, 8); // a jump away from own land
        assertNull(claim(8, 0));
        player.performCommand("claim auto");
        walk(8, 2);
        assertNull(claim(2, 0), "switched off");
    }

    @Test
    void autoClaimStopsAtTheLimit() {
        set("claims.default-chunk-limit", 2);
        set("claim-blocks.chunks-per-hour", 0);
        player.performCommand("claim auto");
        walk(0, 1);
        walk(1, 2);
        assertNull(claim(2, 0));
        assertFalse(plugin.easyClaim().isWalking(player.getUniqueId()));
    }

    @Test
    void newPlayersGetAHintOnlyWithoutLand() {
        PlayerMock fresh = server.addPlayer("New");
        server.getScheduler().performTicks(220);
        assertTrue(said(fresh).contains("/claim tool"));
        player.performCommand("claim");
        player.disconnect();
        said(player);
        player.reconnect();
        server.getScheduler().performTicks(220);
        assertFalse(said(player).contains("/claim tool"));
    }

    private static String said(PlayerMock p) {
        StringBuilder out = new StringBuilder();
        net.kyori.adventure.text.Component c;
        while ((c = p.nextComponentMessage()) != null) {
            out.append(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c)).append('\n');
        }
        return out.toString();
    }
}
