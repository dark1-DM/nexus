package dev.nexus.graves;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.graves.menu.GraveListMenu;
import dev.nexus.graves.menu.GraveMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusGravesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusGraves plugin;
    private World world;
    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private GraveService service;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusGraves.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                world.getBlockAt(x, 63, z).setType(Material.STONE);
            }
        }
        service = new GraveService(plugin, new GraveStore(core.database()), plugin.messages(), plugin.service().settings(), clock::get);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        p.setLocation(new Location(world, 0.5, 64, 0.5));
        core.database().awaitQueued(5000);
        server.getScheduler().performTicks(3);
        drain(p);
        return p;
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static List<ItemStack> loot() {
        return new ArrayList<>(List.of(new ItemStack(Material.DIAMOND, 5), new ItemStack(Material.IRON_SWORD), new ItemStack(Material.BREAD, 20)));
    }

    private Grave make(PlayerMock victim) {
        return service.create(victim, loot(), 30, null, victim.getLocation()).orElseThrow();
    }

    @Test
    void deathMakesGraveAndStoresIt() throws Exception {
        PlayerMock p = join("Alex");
        Grave g = make(p);
        Block b = world.getBlockAt(g.x(), g.y(), g.z());
        assertEquals(plugin.service().settings().marker(), b.getType());
        assertTrue(service.at(b).isPresent());
        assertEquals(1, new GraveStore(core.database()).loadAll().size());
        assertEquals(3, new GraveStore(core.database()).loadAll().get(0).items().size());
        assertEquals(30, g.xp());
    }

    @Test
    void deathEventMovesTheDropsIntoTheGrave() {
        PlayerMock p = join("Alex");
        List<ItemStack> drops = loot();
        var event = new org.bukkit.event.entity.PlayerDeathEvent(p, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(), drops, 12,
                Component.text("died"), false);
        server.getPluginManager().callEvent(event);
        assertTrue(event.getDrops().isEmpty());
        assertEquals(0, event.getDroppedExp());
        assertEquals(1, plugin.service().count(p.getUniqueId()));
        assertTrue(drain(p).contains("grave"));
    }

    @Test
    void keepInventoryAndDisabledPermissionLeaveTheDeathAlone() {
        PlayerMock p = join("Alex");
        var keep = new org.bukkit.event.entity.PlayerDeathEvent(p, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(), loot(), 0,
                Component.text("died"), false);
        keep.setKeepInventory(true);
        server.getPluginManager().callEvent(keep);
        assertEquals(3, keep.getDrops().size());
        PlayerMock q = join("Bo");
        q.addAttachment(plugin, "nexusgraves.use", false);
        var denied = new org.bukkit.event.entity.PlayerDeathEvent(q, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(), loot(), 0,
                Component.text("died"), false);
        server.getPluginManager().callEvent(denied);
        assertEquals(3, denied.getDrops().size());
        assertEquals(0, plugin.service().all().size());
    }

    @Test
    void aLateKeepInventoryDecisionMakesNoGrave() {
        PlayerMock p = join("Alex");
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
            public void keep(org.bukkit.event.entity.PlayerDeathEvent e) {
                e.setKeepInventory(true);
            }
        }, plugin);
        var event = new org.bukkit.event.entity.PlayerDeathEvent(p, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(), loot(), 12,
                Component.text("died"), false);
        server.getPluginManager().callEvent(event);
        assertEquals(3, event.getDrops().size());
        assertEquals(0, plugin.service().count(p.getUniqueId()));
    }

    @Test
    void takeHandsOutOnceAndRemovesTheGrave() throws Exception {
        PlayerMock p = join("Alex");
        Grave g = make(p);
        assertEquals(GraveService.TakeResult.OK, service.take(p, g));
        assertTrue(p.getInventory().contains(Material.DIAMOND, 5));
        assertEquals(0, new GraveStore(core.database()).loadAll().size());
        assertEquals(GraveService.TakeResult.GONE, service.take(p, g));
        assertEquals(5, countOf(p, Material.DIAMOND));
        assertTrue(service.at(world.getBlockAt(g.x(), g.y(), g.z())).isEmpty());
        assertEquals(Material.AIR, world.getBlockAt(g.x(), g.y(), g.z()).getType());
    }

    private static int countOf(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack i : p.getInventory().getContents()) {
            if (i != null && i.getType() == m) {
                n += i.getAmount();
            }
        }
        return n;
    }

    @Test
    void fullInventoryKeepsTheRestInTheGrave() throws Exception {
        PlayerMock p = join("Alex");
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, new ItemStack(Material.COBBLESTONE, 64));
        }
        p.getInventory().setItem(5, new ItemStack(Material.BREAD, 10));
        Grave g = make(p);
        assertEquals(GraveService.TakeResult.PARTIAL, service.take(p, g));
        assertEquals(30, countOf(p, Material.BREAD));
        assertEquals(0, countOf(p, Material.DIAMOND));
        assertEquals(2, new GraveStore(core.database()).loadAll().get(0).items().size());
        assertEquals(GraveService.TakeResult.NOTHING_FIT, service.take(p, g));
        p.getInventory().clear();
        assertEquals(GraveService.TakeResult.OK, service.take(p, g));
        assertEquals(5, countOf(p, Material.DIAMOND));
        assertEquals(0, new GraveStore(core.database()).loadAll().size());
    }

    @Test
    void experienceIsHandedOutOnlyOnce() {
        PlayerMock p = join("Alex");
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, new ItemStack(Material.COBBLESTONE, 64));
        }
        Grave g = make(p);
        int before = p.getTotalExperience();
        assertEquals(GraveService.TakeResult.PARTIAL, service.take(p, g));
        assertEquals(before + 30, p.getTotalExperience());
        assertEquals(0, g.xp());
        assertEquals(GraveService.TakeResult.NOTHING_FIT, service.take(p, g));
        assertEquals(before + 30, p.getTotalExperience());
    }

    @Test
    void accessFollowsTheOwnerWindow() {
        PlayerMock owner = join("Alex");
        PlayerMock other = join("Bo");
        PlayerMock staff = join("Cy");
        staff.addAttachment(plugin, "nexusgraves.admin", true);
        Grave g = make(owner);
        assertEquals(GraveService.Access.OWNER, service.access(owner, g));
        assertEquals(GraveService.Access.DENIED, service.access(other, g));
        assertEquals(GraveService.Access.ADMIN, service.access(staff, g));
        clock.addAndGet(299_000);
        assertEquals(GraveService.Access.DENIED, service.access(other, g));
        clock.addAndGet(2_000);
        assertEquals(GraveService.Access.PUBLIC, service.access(other, g));
    }

    @Test
    void killerMayOpenDuringTheWindowOnlyWhenEnabled() {
        PlayerMock owner = join("Alex");
        PlayerMock killer = join("Bo");
        Grave g = service.create(owner, loot(), 0, killer.getUniqueId(), owner.getLocation()).orElseThrow();
        assertEquals(GraveService.Access.DENIED, service.access(killer, g));
        plugin.settingsFile().set("killer-access", true);
        service.update(GraveSettings.from(plugin.settingsFile()));
        assertEquals(GraveService.Access.KILLER, service.access(killer, g));
    }

    @Test
    void expiryDropsTheItemsAndRemovesTheRow() throws Exception {
        PlayerMock p = join("Alex");
        Grave g = make(p);
        clock.addAndGet(1_801_000);
        assertEquals(1, service.tick());
        assertEquals(0, new GraveStore(core.database()).loadAll().size());
        long dropped = world.getEntitiesByClass(org.bukkit.entity.Item.class).stream().mapToInt(i -> i.getItemStack().getAmount()).sum();
        assertEquals(5 + 1 + 20, dropped);
        assertEquals(Material.AIR, world.getBlockAt(g.x(), g.y(), g.z()).getType());
        assertTrue(drain(p).contains("gone"));
    }

    @Test
    void expiryCanDiscardInstead() {
        plugin.settingsFile().set("on-expire", "delete");
        service.update(GraveSettings.from(plugin.settingsFile()));
        PlayerMock p = join("Alex");
        make(p);
        clock.addAndGet(1_801_000);
        service.tick();
        assertEquals(0, world.getEntitiesByClass(org.bukkit.entity.Item.class).size());
    }

    @Test
    void theOldestGraveGivesWayAtTheLimit() {
        plugin.settingsFile().set("max-graves", 2);
        service.update(GraveSettings.from(plugin.settingsFile()));
        PlayerMock p = join("Alex");
        Grave first = make(p);
        clock.addAndGet(1000);
        p.setLocation(new Location(world, 6.5, 64, 6.5));
        make(p);
        clock.addAndGet(1000);
        p.setLocation(new Location(world, -6.5, 64, -6.5));
        Grave third = make(p);
        assertEquals(2, service.count(p.getUniqueId()));
        assertTrue(service.byRef(first.ref()).isEmpty());
        assertTrue(service.byRef(third.ref()).isPresent());
    }

    @Test
    void twoDeathsOnTheSameSpotGetDifferentBlocks() {
        PlayerMock p = join("Alex");
        Grave a = make(p);
        Grave b = make(p);
        assertNotEquals(a.blockKey(), b.blockKey());
    }

    @Test
    void deathInTheVoidFallsBackToTheSpawn() {
        PlayerMock p = join("Alex");
        Grave g = service.create(p, loot(), 0, null, new Location(world, 0.5, -200, 0.5)).orElseThrow();
        assertTrue(g.y() > world.getMinHeight());
        assertTrue(world.getBlockAt(g.x(), g.y() - 1, g.z()).getType().isSolid());
    }

    @Test
    void liquidAndLavaAreNotChosen() {
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                world.getBlockAt(x, 64, z).setType(Material.WATER);
            }
        }
        PlayerMock p = join("Alex");
        Grave g = service.create(p, loot(), 0, null, new Location(world, 0.5, 64, 0.5)).orElse(null);
        if (g != null) {
            assertFalse(world.getBlockAt(g.x(), g.y(), g.z()).isLiquid());
            assertFalse(world.getBlockAt(g.x(), g.y() - 1, g.z()).isLiquid());
        }
    }

    @Test
    void graveSurvivesARestart() throws Exception {
        PlayerMock p = join("Alex");
        Grave g = make(p);
        world.getBlockAt(g.x(), g.y(), g.z()).setType(Material.AIR);
        world.loadChunk(g.x() >> 4, g.z() >> 4);
        GraveService fresh = new GraveService(plugin, new GraveStore(core.database()), plugin.messages(), plugin.service().settings(), clock::get);
        assertEquals(1, fresh.load());
        Grave back = fresh.byRef(g.ref()).orElseThrow();
        assertEquals(3, back.items().size());
        assertEquals(30, back.xp());
        assertEquals(plugin.service().settings().marker(), world.getBlockAt(g.x(), g.y(), g.z()).getType());
    }

    @Test
    void theBlockCannotBeBrokenOrBlownUp() {
        PlayerMock p = join("Alex");
        Grave g = plugin.service().create(p, loot(), 0, null, p.getLocation()).orElseThrow();
        Block b = world.getBlockAt(g.x(), g.y(), g.z());
        var br = new org.bukkit.event.block.BlockBreakEvent(b, p);
        server.getPluginManager().callEvent(br);
        assertTrue(br.isCancelled());
        List<Block> blocks = new ArrayList<>(List.of(b, world.getBlockAt(9, 63, 9)));
        var ex = new org.bukkit.event.entity.EntityExplodeEvent(p, p.getLocation(), blocks, 1f, org.bukkit.ExplosionResult.DESTROY);
        server.getPluginManager().callEvent(ex);
        assertEquals(1, ex.blockList().size());
        assertTrue(plugin.service().at(b).isPresent());
    }

    @Test
    void menusOpenAndTakeThroughTheClick() {
        PlayerMock p = join("Alex");
        Grave g = plugin.service().create(p, loot(), 0, null, p.getLocation()).orElseThrow();
        new GraveListMenu(plugin, p.getUniqueId()).open(p);
        assertTrue(p.getOpenInventory().getTopInventory().getHolder() instanceof GraveListMenu);
        GraveMenu menu = new GraveMenu(plugin, g, null);
        menu.open(p);
        server.getScheduler().performTicks(2);
        int take = -1;
        for (var e : menu.items().entrySet()) {
            if (e.getValue().item().getType() == Material.LIME_DYE) {
                take = e.getKey();
            }
        }
        assertTrue(take >= 0);
        menu.performClick(p, take);
        assertTrue(p.getInventory().contains(Material.DIAMOND, 5));
        assertTrue(plugin.service().byRef(g.ref()).isEmpty());
    }

    @Test
    void strangersAreTurnedAwayAtTheMenu() {
        PlayerMock owner = join("Alex");
        PlayerMock other = join("Bo");
        Grave g = plugin.service().create(owner, loot(), 0, null, owner.getLocation()).orElseThrow();
        GraveMenu menu = new GraveMenu(plugin, g, null);
        menu.open(other);
        server.getScheduler().performTicks(2);
        int take = -1;
        for (var e : menu.items().entrySet()) {
            if (e.getValue().item().getType() == Material.LIME_DYE) {
                take = e.getKey();
            }
        }
        menu.performClick(other, take);
        assertEquals(0, countOf(other, Material.DIAMOND));
        assertTrue(plugin.service().byRef(g.ref()).isPresent());
    }

    @Test
    void commandsListAndTrack() {
        PlayerMock p = join("Alex");
        plugin.service().create(p, loot(), 0, null, new Location(world, 8.5, 64, 8.5));
        p.performCommand("grave track");
        assertTrue(drain(p).contains("compass"));
        assertEquals(8, p.getCompassTarget().getBlockX());
        p.performCommand("grave");
        assertTrue(p.getOpenInventory().getTopInventory().getHolder() instanceof GraveListMenu);
    }

    @Test
    void cancelledCreateEventLeavesTheDeathAlone() {
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(GraveCreateEvent e) {
                e.setCancelled(true);
            }
        }, plugin);
        PlayerMock p = join("Alex");
        assertTrue(service.create(p, loot(), 0, null, p.getLocation()).isEmpty());
        assertEquals(0, service.all().size());
    }

    @Test
    void pvpDeathsCanBeLeftToTheServer() {
        plugin.settingsFile().set("pvp-graves", false);
        plugin.service().update(GraveSettings.from(plugin.settingsFile()));
        PlayerMock victim = join("Alex");
        PlayerMock killer = join("Bo");
        victim.damage(1000, killer);
        var drops = loot();
        var event = new org.bukkit.event.entity.PlayerDeathEvent(victim, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK)
                .withCausingEntity(killer).withDirectEntity(killer).build(), drops, 0, Component.text("x"), false);
        server.getPluginManager().callEvent(event);
        assertEquals(3, event.getDrops().size());
    }
}
