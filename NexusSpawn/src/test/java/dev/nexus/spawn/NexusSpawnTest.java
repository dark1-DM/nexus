package dev.nexus.spawn;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.spawn.menu.SpawnsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusSpawnTest {

    private ServerMock server;
    private NexusCore core;
    private NexusSpawn plugin;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusSpawn.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        core.teleports().setExecutor((p, loc) -> CompletableFuture.completedFuture(p.teleport(loc)));
        plugin.settingsFile().set("teleport.delay-seconds", 0);
        plugin.settingsFile().save();
        plugin.reload();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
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

    private void setSpawn(String name, int x, int priority, String permission) {
        assertTrue(plugin.spawns().set(name, new Location(world, x + 0.5, 64, 0.5), permission, priority));
    }

    @Test
    void spawnWithoutSetSpawnUsesWorldSpawn() throws Exception {
        PlayerMock p = join("Alice");
        p.teleport(new Location(world, 500, 64, 500));
        p.performCommand("spawn");
        server.getScheduler().performTicks(2);
        assertEquals(world.getSpawnLocation().getBlockX(), p.getLocation().getBlockX());
        assertEquals(world.getSpawnLocation().getBlockZ(), p.getLocation().getBlockZ());
    }

    @Test
    void setSpawnPrioritiesAndPermissions() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        admin.teleport(new Location(world, 100.5, 70, 100.5));
        admin.performCommand("setspawn");
        assertTrue(drain(admin).contains("Spawn main set at 100, 70, 100"));
        setSpawn("vip", 200, 10, "nexusspawn.spawn.vip");

        PlayerMock bob = join("Bob");
        assertEquals("main", plugin.spawns().best(bob).name());
        bob.performCommand("spawn");
        server.getScheduler().performTicks(2);
        assertEquals(100, bob.getLocation().getBlockX());

        bob.addAttachment(plugin, "nexusspawn.spawn.vip", true);
        assertEquals("vip", plugin.spawns().best(bob).name());
        bob.performCommand("spawn main");
        server.getScheduler().performTicks(2);
        assertEquals(100, bob.getLocation().getBlockX());

        PlayerMock carl = join("Carl");
        carl.performCommand("spawn vip");
        assertTrue(drain(carl).contains("There is no spawn called vip"));

        // Deleting persists through a reload.
        admin.performCommand("delspawn vip");
        plugin.reload();
        assertNull(plugin.spawns().get("vip"));
        assertEquals(1, plugin.spawns().all().size());

        admin.performCommand("spawns");
        assertInstanceOf(SpawnsMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        assertEquals(Material.RED_BED, admin.getOpenInventory().getTopInventory().getItem(10).getType());
    }

    @Test
    void firstJoinTeleportAndJoinQuitMessages() throws Exception {
        setSpawn("main", 100, 0, "");
        setSpawn("first-join", 300, 0, "");
        PlayerMock p = server.addPlayer("Newbie");
        settle();
        assertEquals(300, p.getLocation().getBlockX(), "brand-new players appear at the first-join spawn");
        // The first-join spawn is never picked by /spawn.
        assertEquals("main", plugin.spawns().best(p).name());

        PlayerJoinEvent join = new PlayerJoinEvent(p, Component.text("vanilla"));
        server.getPluginManager().callEvent(join);
        String text = TextFormatter.plain(join.joinMessage());
        assertTrue(text.contains("Newbie joined for the first time"), text);
        assertTrue(drain(p).contains("Welcome to the server, Newbie"));

        PlayerQuitEvent quit = new PlayerQuitEvent(p, Component.text("vanilla"), PlayerQuitEvent.QuitReason.DISCONNECTED);
        server.getPluginManager().callEvent(quit);
        assertTrue(TextFormatter.plain(quit.quitMessage()).contains("[-] Newbie"));

        p.addAttachment(plugin, "nexusspawn.silent", true);
        PlayerJoinEvent silent = new PlayerJoinEvent(p, Component.text("vanilla"));
        server.getPluginManager().callEvent(silent);
        assertNull(silent.joinMessage());
    }

    @Test
    void spawnProtection() throws Exception {
        setSpawn("main", 0, 0, "");
        PlayerMock p = join("Alice");
        PlayerMock q = join("Bob");
        Block inside = world.getBlockAt(10, 64, 10);
        inside.setType(Material.STONE);
        BlockBreakEvent br = new BlockBreakEvent(inside, p);
        server.getPluginManager().callEvent(br);
        assertTrue(br.isCancelled());
        Block outside = world.getBlockAt(40, 64, 0);
        outside.setType(Material.STONE);
        BlockBreakEvent ok = new BlockBreakEvent(outside, p);
        server.getPluginManager().callEvent(ok);
        assertFalse(ok.isCancelled());
        p.addAttachment(plugin, "nexusspawn.bypass.protection", true);
        BlockBreakEvent bypass = new BlockBreakEvent(inside, p);
        server.getPluginManager().callEvent(bypass);
        assertFalse(bypass.isCancelled());

        p.teleport(new Location(world, 5, 64, 5));
        q.teleport(new Location(world, 6, 64, 5));
        @SuppressWarnings("deprecation")
        EntityDamageByEntityEvent pvp = new EntityDamageByEntityEvent(p, q, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2);
        server.getPluginManager().callEvent(pvp);
        assertTrue(pvp.isCancelled());

        @SuppressWarnings("deprecation")
        EntityDamageEvent fall = new EntityDamageEvent(q, EntityDamageEvent.DamageCause.FALL, 4);
        server.getPluginManager().callEvent(fall);
        assertTrue(fall.isCancelled());
        q.setFoodLevel(20);
        assertEquals(20, q.getFoodLevel());
        assertTrue(plugin.protection().inside(q.getLocation()), q.getLocation().toString());
        FoodLevelChangeEvent hunger = new FoodLevelChangeEvent(q, 19);
        server.getPluginManager().callEvent(hunger);
        assertTrue(hunger.isCancelled());

        q.teleport(new Location(world, 100, 64, 100));
        @SuppressWarnings("deprecation")
        EntityDamageEvent away = new EntityDamageEvent(q, EntityDamageEvent.DamageCause.FALL, 4);
        server.getPluginManager().callEvent(away);
        assertFalse(away.isCancelled());
        assertEquals("no", core.placeholders().resolve(q, "spawn_in_protection"));
    }

    @Test
    void respawnAndVoidRescue() throws Exception {
        setSpawn("main", 50, 0, "");
        PlayerMock p = join("Alice");
        PlayerRespawnEvent respawn = new PlayerRespawnEvent(p, new Location(world, 0, 64, 0), false, false, false,
                PlayerRespawnEvent.RespawnReason.DEATH);
        server.getPluginManager().callEvent(respawn);
        assertEquals(50, respawn.getRespawnLocation().getBlockX());

        PlayerRespawnEvent bed = new PlayerRespawnEvent(p, new Location(world, 7, 64, 7), true, false, false,
                PlayerRespawnEvent.RespawnReason.DEATH);
        server.getPluginManager().callEvent(bed);
        assertEquals(7, bed.getRespawnLocation().getBlockX(), "beds win unless respawn.ignore-beds");

        Location from = new Location(world, 0, world.getMinHeight() - 5, 0);
        Location to = new Location(world, 0, world.getMinHeight() - 20, 0);
        PlayerMoveEvent fall = new PlayerMoveEvent(p, from, to);
        server.getPluginManager().callEvent(fall);
        assertEquals(50, fall.getTo().getBlockX());
        assertTrue(drain(p).contains("fell out of the world"));
    }

    @Test
    void worldSpecificSpawns() throws Exception {
        World nether = server.addSimpleWorld("world_nether");
        World mining = server.addSimpleWorld("mining");
        setSpawn("main", 0, 0, "");
        assertTrue(plugin.spawns().set("nether", new Location(nether, 10.5, 70, 10.5), "", 50));
        assertTrue(plugin.spawns().set("mine", new Location(mining, 3.5, 80, 3.5), "", 0));
        PlayerMock op = join("Op");
        op.setOp(true);
        op.performCommand("spawns world nowhere nether");
        assertTrue(drain(op).contains("no loaded world called nowhere"));
        op.performCommand("spawns world world_nether nether");
        assertTrue(drain(op).contains("now use the spawn nether"));
        op.performCommand("spawns worlds");
        assertTrue(drain(op).contains("world_nether → nether"));

        PlayerMock p = join("Walker");
        // The nether spawn has the highest priority but is linked to its world, so the overworld still uses main.
        p.teleport(new Location(world, 100, 64, 100));
        p.performCommand("spawn");
        settle();
        assertEquals(0.5, p.getLocation().getX(), 0.01);
        assertEquals(world, p.getWorld());
        // In the nether, /spawn and respawning use the nether spawn.
        p.teleport(new Location(nether, 200, 64, 200));
        p.performCommand("spawn");
        settle();
        assertEquals(nether, p.getWorld());
        assertEquals(10.5, p.getLocation().getX(), 0.01);
        p.teleport(new Location(nether, 300, 64, 300));
        PlayerRespawnEvent respawn = new PlayerRespawnEvent(p, new Location(nether, 0, 64, 0), false, false, false,
                PlayerRespawnEvent.RespawnReason.DEATH);
        server.getPluginManager().callEvent(respawn);
        assertEquals(10.5, respawn.getRespawnLocation().getX(), 0.01);

        // same-world: an unlisted world uses a spawn located in it.
        p.teleport(new Location(mining, 50, 64, 50));
        p.performCommand("spawn");
        settle();
        assertEquals(world, p.getWorld(), "same-world is off by default");
        plugin.settingsFile().set("world-spawns.same-world", true);
        p.teleport(new Location(mining, 50, 64, 50));
        p.performCommand("spawn");
        settle();
        assertEquals(mining, p.getWorld());
        assertEquals(3.5, p.getLocation().getX(), 0.01);

        op.performCommand("spawns world world_nether none");
        assertTrue(drain(op).contains("no longer has its own spawn"));
        assertTrue(plugin.spawns().worldSpawnNames().isEmpty());
        plugin.reload();
        assertTrue(plugin.spawns().worldSpawnNames().isEmpty(), "saved to config.yml");
    }

    @Test
    void onboardingRunsStepsForNewPlayers() throws Exception {
        plugin.settingsFile().raw().set("onboarding.steps", java.util.List.of(
                java.util.Map.of("delay-seconds", 1, "message", "onboarding.spawn"),
                java.util.Map.of("delay-seconds", 2, "message", "onboarding.done", "player-commands", java.util.List.of("spawns"),
                        "commands", java.util.List.of("say hello {player}"))));
        PlayerMock p = server.addPlayer("Newbie");
        drain(p);
        assertTrue(plugin.onboarding().isRunning(p));
        server.getScheduler().performTicks(20);
        assertTrue(drain(p).contains("This is spawn"));
        server.getScheduler().performTicks(20);
        assertTrue(plugin.onboarding().isRunning(p), "second step waits 2 seconds");
        server.getScheduler().performTicks(25);
        assertFalse(plugin.onboarding().isRunning(p));
        assertInstanceOf(SpawnsMenu.class, p.getOpenInventory().getTopInventory().getHolder(), "player command ran");

        // Returning players don't get it; quitting stops it; admins can replay it.
        p.closeInventory();
        PlayerMock op = join("Admin");
        op.setOp(true);
        op.performCommand("spawns onboarding Newbie");
        assertTrue(drain(op).contains("Started the onboarding for Newbie"));
        assertTrue(plugin.onboarding().isRunning(p));
        p.disconnect();
        assertFalse(plugin.onboarding().isRunning(p));

        plugin.settingsFile().set("onboarding.enabled", false);
        PlayerMock q = server.addPlayer("Second");
        assertFalse(plugin.onboarding().isRunning(q));
    }

    @Test
    void importsEssentialsSpawns() throws Exception {
        java.io.File ess = new java.io.File(plugin.getDataFolder().getParentFile(), "Essentials");
        ess.mkdirs();
        java.nio.file.Files.writeString(new java.io.File(ess, "spawn.yml").toPath(), """
                spawns:
                  default:
                    world: %s
                    world-name: world
                    x: 12.5
                    y: 80.0
                    z: -3.5
                    yaw: 90.0
                    pitch: 0.0
                  vip:
                    world: world
                    x: 40.5
                    y: 80.0
                    z: 40.5
                  newbie:
                    world: world
                    x: -100.5
                    y: 70.0
                    z: 0.5
                  gone:
                    world: no_such_world
                    x: 1
                    y: 1
                    z: 1
                """.formatted(world.getUID()));
        java.nio.file.Files.writeString(new java.io.File(ess, "config.yml").toPath(), "newbies:\n  spawnpoint: newbie\n");
        PlayerMock op = join("Op");
        op.setOp(true);
        op.performCommand("spawns import essentials");
        String out = "";
        for (int i = 0; i < 50 && !out.contains("Imported"); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
            out += drain(op);
        }
        assertTrue(out.contains("Imported 4 spawns"), out);
        assertTrue(out.contains("1 in worlds that aren't loaded"), out);
        assertEquals(12.5, plugin.spawns().get("main").location().x(), 0.01);
        assertEquals("group.vip", plugin.spawns().get("vip").permission());
        assertEquals(10, plugin.spawns().get("vip").priority());
        assertEquals(-100.5, plugin.spawns().get("first-join").location().x(), 0.01);
        PlayerMock p = join("Plain");
        p.performCommand("spawn");
        settle();
        assertEquals(12.5, p.getLocation().getX(), 0.01, "players without group.vip use the default spawn");
        p.addAttachment(plugin, "group.vip", true);
        p.performCommand("spawn");
        settle();
        assertEquals(40.5, p.getLocation().getX(), 0.01);
        op.performCommand("spawns import essentials");
        out = "";
        for (int i = 0; i < 50 && !out.contains("Imported"); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
            out += drain(op);
        }
        assertTrue(out.contains("Imported 0 spawns") && out.contains("Skipped 4"), out);
    }
}
