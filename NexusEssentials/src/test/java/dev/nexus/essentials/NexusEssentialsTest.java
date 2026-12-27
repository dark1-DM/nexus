package dev.nexus.essentials;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusEssentialsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEssentials essentials;
    private WorldMock world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
        essentials = MockBukkit.load(NexusEssentials.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name, double x) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        world.getBlockAt((int) x, 63, 0).setType(Material.STONE);
        p.teleport(new Location(world, x + 0.5, 64, 0.5));
        drain(p);
        return p;
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    /** Lets the warm-up run out. */
    private void warmUp() {
        server.getScheduler().performTicks(20L * 6);
    }

    @Test
    void anAcceptedRequestBringsTheSenderToTheTarget() throws Exception {
        PlayerMock alex = join("Alex", 0);
        PlayerMock sam = join("Sam", 40);
        alex.performCommand("tpa Sam");
        assertTrue(drain(sam).contains("Alex wants to teleport to you"));
        sam.performCommand("tpaccept");
        warmUp();
        assertEquals(40, alex.getLocation().getBlockX());
        assertEquals(40, sam.getLocation().getBlockX());
    }

    @Test
    void tpahereBringsTheTargetAndBackReturns() throws Exception {
        PlayerMock alex = join("Alex", 0);
        PlayerMock sam = join("Sam", 40);
        alex.performCommand("tpahere Sam");
        sam.performCommand("tpaccept Alex");
        warmUp();
        assertEquals(0, sam.getLocation().getBlockX());
        sam.performCommand("back");
        warmUp();
        assertEquals(40, sam.getLocation().getBlockX());
    }

    @Test
    void requestsExpire() throws Exception {
        AtomicLong now = new AtomicLong(1_000_000);
        essentials.tpa().clock(now::get);
        PlayerMock alex = join("Alex", 0);
        PlayerMock sam = join("Sam", 40);
        alex.performCommand("tpa Sam");
        drain(sam);
        now.addAndGet(61_000);
        sam.performCommand("tpaccept");
        warmUp();
        assertTrue(drain(sam).contains("no teleport request"));
        assertEquals(0, alex.getLocation().getBlockX());
    }

    @Test
    void aPlayerWhoTurnedRequestsOffIsLeftAlone() throws Exception {
        PlayerMock alex = join("Alex", 0);
        PlayerMock sam = join("Sam", 40);
        sam.performCommand("tptoggle");
        settle();
        drain(sam);
        alex.performCommand("tpa Sam");
        assertTrue(drain(alex).contains("not taking teleport requests"));
        assertTrue(essentials.tpa().pending(sam.getUniqueId()).isEmpty());
    }

    @Test
    void leavingDropsRequestsAndBackPoint() throws Exception {
        PlayerMock alex = join("Alex", 0);
        PlayerMock sam = join("Sam", 40);
        alex.performCommand("tpa Sam");
        alex.disconnect();
        assertTrue(essentials.tpa().pending(sam.getUniqueId()).isEmpty());
        assertNull(essentials.back().point(alex.getUniqueId()));
    }

    @Test
    void rtpSkipsExcludedSpotsAndLandsOnSolidGround() throws Exception {
        essentials.settingsFile().set("rtp.min-radius", 100);
        essentials.settingsFile().set("rtp.max-radius", 100);
        essentials.rtp().loader(l -> CompletableFuture.completedFuture(null));
        PlayerMock alex = join("Alex", 0);
        Location column = essentials.rtp().randomSpot(world);
        Location feet = essentials.rtp().surface(alex, column);
        assertNotNull(feet, "a flat world always has ground");
        assertTrue(feet.getBlock().getRelative(0, -1, 0).getType().isSolid());
        essentials.rtp().addExclusion(l -> true);
        assertNull(essentials.rtp().surface(alex, column));
        alex.performCommand("rtp");
        server.getScheduler().performTicks(100);
        assertTrue(drain(alex).contains("No safe place"));
    }

    @Test
    void idlePlayersAreMarkedAwayUntilTheyDoSomething() throws Exception {
        AtomicLong now = new AtomicLong(1_000_000);
        essentials.afk().clock(now::get);
        PlayerMock alex = join("Alex", 0);
        essentials.afk().check();
        now.addAndGet(301_000);
        essentials.afk().check();
        assertTrue(essentials.afk().isAway(alex.getUniqueId()));
        essentials.afk().active(alex);
        assertFalse(essentials.afk().isAway(alex.getUniqueId()));
    }

    @Test
    void cleanupKeepsNamedItems() {
        Item plain = world.dropItem(new Location(world, 0, 64, 0), new ItemStack(Material.DIRT));
        ItemStack named = new ItemStack(Material.DIAMOND_SWORD);
        ItemMeta meta = named.getItemMeta();
        meta.displayName(Component.text("Excalibur"));
        named.setItemMeta(meta);
        Item special = world.dropItem(new Location(world, 1, 64, 0), named);
        assertTrue(ItemCleanup.removable(plain));
        assertFalse(ItemCleanup.removable(special));
        plain.setPickupDelay(32767);
        assertFalse(ItemCleanup.removable(plain), "display items are never picked up and never removed");
    }

    @Test
    void hatWearsOneItemAndReturnsTheOldHelmet() throws Exception {
        PlayerMock alex = join("Alex", 0);
        alex.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET));
        alex.getInventory().setItemInMainHand(new ItemStack(Material.PUMPKIN, 3));
        alex.performCommand("hat");
        assertEquals(Material.PUMPKIN, alex.getInventory().getHelmet().getType());
        assertEquals(2, alex.getInventory().getItemInMainHand().getAmount());
        assertTrue(alex.getInventory().contains(Material.IRON_HELMET));
    }

    @Test
    void othersAreToldWhenSomeoneGoesAwayAndComesBack() throws Exception {
        PlayerMock alex = join("Alex", 0);
        PlayerMock sam = join("Sam", 40);
        alex.performCommand("afk");
        assertTrue(drain(sam).contains("Alex is now away."));
        alex.performCommand("afk");
        assertTrue(drain(sam).contains("Alex is back."));
    }

    @Test
    void theEverydayCommandsAnswer() throws Exception {
        PlayerMock alex = join("Alex", 0);
        alex.performCommand("rules");
        assertTrue(drain(alex).contains("Server rules"));
        alex.performCommand("seen Alex");
        assertTrue(drain(alex).contains("is online now"));
        alex.performCommand("tpa");
        assertNotNull(alex.getOpenInventory().getTopInventory());
    }
}
