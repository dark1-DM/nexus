package dev.nexus.mobs;

import dev.nexus.core.NexusCore;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.loot.Conditions;
import dev.nexus.loot.LootEntry;
import dev.nexus.loot.LootService;
import dev.nexus.loot.LootTable;
import dev.nexus.loot.NexusLoot;
import dev.nexus.loot.Range;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(60)
class NexusMobsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusMobs plugin;
    private LootService loot;
    private MobService mobs;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusLoot.class);
        loot = server.getServicesManager().load(LootService.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin = MockBukkit.load(NexusMobs.class);
        mobs = plugin.mobs();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Location at() {
        return new Location(world, 5, 64, 5);
    }

    private PlayerMock player(String name) {
        PlayerMock p = server.addPlayer(name);
        p.setLocation(new Location(world, 5, 64, 5));
        return p;
    }

    private MobDefinition parse(String yaml, List<String> errors) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(yaml);
        } catch (Exception e) {
            fail(e);
        }
        return MobDefinition.from("test", y, errors);
    }

    private LivingEntity spawn(String id) {
        var r = mobs.spawn(id, at(), TrackedMob.Source.COMMAND, null);
        assertTrue(r.ok(), r.status().toString());
        return r.entity();
    }

    // ------------------------------------------------------------------ definitions

    @Test
    void theShippedExampleMobsLoad() {
        assertTrue(mobs.definition("crypt_ghoul").isPresent());
        assertTrue(mobs.definition("stone_golem").isPresent());
        assertTrue(plugin.problems().isEmpty(), plugin.problems().toString());
        assertEquals(60.0, mobs.definition("crypt_ghoul").get().health());
        assertEquals(1, mobs.definition("crypt_ghoul").get().onHit().size());
        assertTrue(mobs.definition("stone_golem").get().chase());
    }

    @Test
    void badEntriesAreReportedNotLoaded() {
        List<String> errors = new ArrayList<>();
        assertNull(parse("type: NOT_A_MOB", errors));
        assertNull(parse("type: ARROW", errors));
        assertNotNull(parse("type: ZOMBIE\nequipment:\n  HEAD: NOT_A_THING\n  WRONG: IRON_HELMET\non-hit:\n  - \"nosuch:3:1\"\n  - \"slowness:x:1\"", errors));
        assertNull(MobDefinition.from("Bad Id!", new YamlConfiguration(), errors));
        assertEquals(7, errors.size(), errors.toString());
    }

    @Test
    void numbersAreClamped() {
        var d = parse("type: ZOMBIE\nspawn:\n  chance: 7\n  min-distance: 1\n  max-nearby: 0\nxp: -5\nmax-alive: -3", new ArrayList<>());
        assertEquals(1.0, d.spawn().chance());
        assertEquals(4, d.spawn().minDistance());
        assertEquals(1, d.spawn().maxNearby());
        assertEquals(0, d.xp());
        assertEquals(0, d.maxAlive());
    }

    // ------------------------------------------------------------------ spawning

    @Test
    void aSpawnedMobGetsItsStatsNameEquipmentAndTag() {
        LivingEntity z = spawn("crypt_ghoul");
        assertInstanceOf(Zombie.class, z);
        assertEquals(60.0, z.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.01);
        assertEquals(60.0, z.getHealth(), 0.01);
        // attack damage is set the same way, but the test server's zombie has no such attribute; the live test checks it
        assertEquals(Material.IRON_HELMET, z.getEquipment().getHelmet().getType());
        assertEquals(0f, z.getEquipment().getDropChance(org.bukkit.inventory.EquipmentSlot.HEAD));
        assertNotNull(z.customName());
        assertEquals("crypt_ghoul", mobs.defIdOf(z).orElseThrow());
        assertTrue(mobs.tracked(z).isPresent());
        assertEquals(1, mobs.alive());
        assertEquals(1, mobs.alive("crypt_ghoul"));
    }

    @Test
    void unknownMobIsRefused() {
        assertEquals(MobService.Status.UNKNOWN, mobs.spawn("nope", at(), TrackedMob.Source.API, null).status());
    }

    @Test
    void theCapsStopSpawning() {
        for (int i = 0; i < 5; i++) {
            spawn("stone_golem");
        }
        assertEquals(MobService.Status.CAP_DEFINITION, mobs.spawn("stone_golem", at(), TrackedMob.Source.API, null).status());
        MobSettings tight = new MobSettings(6, 12, 64, 0, true, true, 20, 2, 30, 10, 60);
        mobs.update(tight, mobs.definitions());
        spawn("crypt_ghoul");
        assertEquals(MobService.Status.CAP_GLOBAL, mobs.spawn("crypt_ghoul", at(), TrackedMob.Source.API, null).status());
        MobSettings chunk = new MobSettings(300, 6, 64, 0, true, true, 20, 2, 30, 10, 60);
        mobs.update(chunk, mobs.definitions());
        assertEquals(MobService.Status.CAP_CHUNK, mobs.spawn("crypt_ghoul", at(), TrackedMob.Source.API, null).status());
    }

    @Test
    void removingMobsFreesTheirSlots() {
        for (int i = 0; i < 3; i++) {
            spawn("crypt_ghoul");
        }
        assertEquals(3, mobs.remove(t -> t.def().id().equals("crypt_ghoul")));
        assertEquals(0, mobs.alive());
        assertEquals(0, world.getEntities().size());
    }

    @Test
    void mobsWithOurTagAreAdoptedAgainAfterAReload() {
        LivingEntity z = spawn("crypt_ghoul");
        mobs.remove(t -> false);
        // simulate a restart: the plugin forgets its list, the entity keeps its tag
        MobService fresh = new MobService(plugin, plugin.nexus(), mobs.store(), mobs.settings(), System::currentTimeMillis);
        fresh.update(mobs.settings(), mobs.definitions());
        assertEquals(0, fresh.alive());
        assertTrue(fresh.adopt(z));
        assertEquals(TrackedMob.Source.RESTORED, fresh.tracked(z).orElseThrow().source());
        assertFalse(fresh.adopt(z), "adopted only once");
    }

    // ------------------------------------------------------------------ damage ledger and death

    private void hit(PlayerMock p, LivingEntity mob, double amount) {
        DamageSource src = DamageSource.builder(DamageType.PLAYER_ATTACK).withCausingEntity(p).withDirectEntity(p).build();
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(p, mob, EntityDamageEvent.DamageCause.ENTITY_ATTACK, src, amount));
    }

    @Test
    void damageIsRecordedPerPlayerAndCappedAtTheMobsHealth() {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        LivingEntity z = spawn("crypt_ghoul");
        hit(a, z, 10);
        hit(a, z, 5);
        hit(b, z, 20);
        Map<java.util.UUID, Double> d = mobs.tracked(z).orElseThrow().damage();
        assertEquals(15.0, d.get(a.getUniqueId()), 0.01);
        assertEquals(20.0, d.get(b.getUniqueId()), 0.01);
        hit(b, z, 500);
        assertEquals(20.0 + 60.0, d.get(b.getUniqueId()), 0.01, "a huge hit counts only what the mob had left (full health in this mock)");
    }

    private EntityDeathEvent die(LivingEntity z, List<ItemStack> drops) {
        EntityDeathEvent e = new EntityDeathEvent(z, DamageSource.builder(DamageType.GENERIC).build(), drops);
        e.setDroppedExp(99);
        server.getPluginManager().callEvent(e);
        return e;
    }

    @Test
    void deathClearsVanillaDropsSetsXpAndFiresTheKillEvent() {
        PlayerMock a = player("Alice");
        LivingEntity z = spawn("crypt_ghoul");
        hit(a, z, 10);
        List<MobKilledEvent> events = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(MobKilledEvent e) {
                events.add(e);
            }
        }, plugin);
        List<ItemStack> drops = new ArrayList<>(List.of(new ItemStack(Material.ROTTEN_FLESH)));
        EntityDeathEvent e = die(z, drops);
        assertTrue(e.getDrops().isEmpty(), "vanilla drops are cleared");
        assertEquals(30, e.getDroppedExp());
        assertEquals(0, mobs.alive());
        assertEquals(1, events.size());
        assertEquals(List.of(a), events.get(0).participants());
    }

    @Test
    void vanillaDropsStayWhenTheMobAsksForThem() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("mobs.keeper.type", "ZOMBIE");
        y.set("mobs.keeper.vanilla-drops", true);
        var d = MobDefinition.from("keeper", y.getConfigurationSection("mobs.keeper"), new ArrayList<>());
        mobs.update(mobs.settings(), Map.of("keeper", d));
        LivingEntity z = spawn("keeper");
        EntityDeathEvent e = die(z, new ArrayList<>(List.of(new ItemStack(Material.ROTTEN_FLESH))));
        assertEquals(1, e.getDrops().size());
    }

    @Test
    void lootIsSharedWithEveryoneWhoHelpedAndIsClose() {
        var entry = new LootEntry("stick", 1, 0, Range.ONE, new RewardBundle(List.of(new ItemStack(Material.STICK)), 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of()), null, Conditions.NONE);
        assertTrue(loot.registerTable(new LootTable("ghoul-loot", Range.ONE, 0, List.of(), List.of(entry), Map.of(),
                dev.nexus.loot.distribution.DistributionMode.PERSONAL)));
        YamlConfiguration y = new YamlConfiguration();
        y.set("type", "ZOMBIE");
        y.set("loot-table", "ghoul-loot");
        y.set("xp", 5);
        mobs.update(mobs.settings(), Map.of("g", MobDefinition.from("g", y, new ArrayList<>())));
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        PlayerMock far = player("Far");
        far.setLocation(new Location(world, 5000, 64, 5000));
        PlayerMock offline = player("Gone");
        LivingEntity z = spawn("g");
        hit(a, z, 10);
        hit(b, z, 4);
        hit(far, z, 100);
        hit(offline, z, 3);
        offline.disconnect();
        die(z, new ArrayList<>());
        assertTrue(a.getInventory().contains(Material.STICK));
        assertTrue(b.getInventory().contains(Material.STICK));
        assertFalse(far.getInventory().contains(Material.STICK), "too far away");
    }

    @Test
    void theMinimumDamageShareKeepsDriveByHitsOut() {
        MobSettings strict = new MobSettings(300, 12, 64, 0.2, true, true, 20, 2, 30, 10, 60);
        mobs.update(strict, mobs.definitions());
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        LivingEntity z = spawn("crypt_ghoul");
        hit(a, z, 50);
        hit(b, z, 2);
        List<MobKilledEvent> events = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(MobKilledEvent e) {
                events.add(e);
            }
        }, plugin);
        die(z, new ArrayList<>());
        assertEquals(List.of(a), events.get(0).participants());
    }

    @Test
    void aKillWithNoDamageRecordFallsBackToTheKiller() {
        PlayerMock a = player("Alice");
        LivingEntity z = spawn("crypt_ghoul");
        z.setKiller(a);
        List<MobKilledEvent> events = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(MobKilledEvent e) {
                events.add(e);
            }
        }, plugin);
        die(z, new ArrayList<>());
        assertEquals(List.of(a), events.get(0).participants());
    }

    @Test
    void killsAreCountedForQuestsAsCustomProgress() {
        PlayerMock a = player("Alice");
        List<String> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(dev.nexus.core.progress.NexusProgressEvent e) {
                seen.add(e.key() + ":" + e.amount());
            }
        }, plugin);
        LivingEntity z = spawn("crypt_ghoul");
        hit(a, z, 10);
        die(z, new ArrayList<>());
        assertTrue(seen.stream().anyMatch(s -> s.toLowerCase().contains("mobs.kill.crypt_ghoul")), seen.toString());
    }

    @Test
    void killsAreLoggedInTheDatabase() throws Exception {
        PlayerMock a = player("Alice");
        LivingEntity z = spawn("crypt_ghoul");
        hit(a, z, 10);
        die(z, new ArrayList<>());
        long end = System.currentTimeMillis() + 4000;
        while (mobs.store().kills(a.getUniqueId(), "crypt_ghoul") == 0 && System.currentTimeMillis() < end) {
            server.getScheduler().performTicks(1);
            Thread.sleep(20);
        }
        assertEquals(1, mobs.store().kills(a.getUniqueId(), "crypt_ghoul"));
        assertEquals(0, mobs.store().kills(a.getUniqueId(), "stone_golem"));
    }

    @Test
    void onHitEffectsAreAppliedToThePlayerTheMobHits() {
        PlayerMock a = player("Alice");
        LivingEntity z = spawn("crypt_ghoul");
        DamageSource src = DamageSource.builder(DamageType.MOB_ATTACK).withCausingEntity(z).withDirectEntity(z).build();
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(z, a, EntityDamageEvent.DamageCause.ENTITY_ATTACK, src, 4));
        assertNotNull(a.getPotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS));
    }

    // ------------------------------------------------------------------ rules, spawners, commands

    @Test
    void timeRulesMatchDayAndNight() {
        assertTrue(NaturalSpawns.timeOk("day", 1000));
        assertFalse(NaturalSpawns.timeOk("day", 14000));
        assertTrue(NaturalSpawns.timeOk("night", 14000));
        assertFalse(NaturalSpawns.timeOk("night", 6000));
        assertTrue(NaturalSpawns.timeOk("any", 6000));
        assertTrue(NaturalSpawns.timeOk("night", 24000 + 14000), "uses the time of day, not the world age");
    }

    @Test
    void spawnersAreSavedAndKeepTheirMobsAlive() throws Exception {
        PlayerMock admin = player("Admin");
        admin.setOp(true);
        admin.performCommand("mobs spawner add crypt_ghoul 3 2 1");
        assertEquals(1, plugin.spawners().all().size());
        var row = plugin.spawners().all().get(0);
        assertEquals("crypt_ghoul-1", row.id());
        assertEquals(1, mobs.store().spawners().size(), "stored in the database");
        // open floor for the spawn spot: MockBukkit worlds are empty so fill a floor
        for (int x = -5; x <= 15; x++) {
            for (int z = -5; z <= 15; z++) {
                world.getBlockAt(x, 63, z).setType(Material.STONE);
            }
        }
        world.loadChunk(0, 0); // the spawner only works in loaded chunks
        var sm = new SpawnerManager(plugin, mobs, mobs.store(), new java.util.concurrent.atomic.AtomicLong(1_000_000)::get, new java.util.Random(1),
                l -> l.getBlock().getType().isAir() && l.clone().add(0, -1, 0).getBlock().getType() == Material.STONE);
        sm.load();
        long t = 1_000_000;
        int spawned = 0;
        for (int i = 0; i < 6; i++) {
            if (sm.tick(row, t + i * 2000L)) {
                spawned++;
            }
        }
        assertEquals(2, spawned, "stops at max 2");
        assertEquals(2, mobs.aliveOfSpawner(row.id()));
        admin.performCommand("mobs spawner remove " + row.id());
        assertTrue(plugin.spawners().all().isEmpty());
        assertTrue(mobs.store().spawners().isEmpty());
    }

    @Test
    void theCommandsSpawnAndRemoveMobs() {
        PlayerMock admin = player("Admin");
        admin.setOp(true);
        admin.performCommand("mobs spawn crypt_ghoul 3");
        assertEquals(3, mobs.alive("crypt_ghoul"));
        admin.performCommand("mobs kill crypt_ghoul");
        assertEquals(0, mobs.alive());
        admin.performCommand("mobs spawn nope");
        assertEquals(0, mobs.alive());
    }

    @Test
    void playersWithoutPermissionCannotSpawnOrPlaceSpawners() {
        PlayerMock p = player("Plain");
        p.addAttachment(plugin, "nexusmobs.spawn", false);
        p.addAttachment(plugin, "nexusmobs.spawners", false);
        p.performCommand("mobs spawn crypt_ghoul");
        p.performCommand("mobs spawner add crypt_ghoul");
        assertEquals(0, mobs.alive());
        assertTrue(plugin.spawners().all().isEmpty());
    }

    @Test
    void theCatalogMenuListsMobsAndSpawnsOnClick() {
        PlayerMock admin = player("Admin");
        admin.setOp(true);
        new dev.nexus.mobs.menu.CatalogMenu(plugin).open(admin);
        server.getScheduler().performTicks(2);
        var inv = admin.getOpenInventory().getTopInventory();
        assertNotNull(inv);
        int found = 0;
        for (var item : inv.getContents()) {
            if (item != null && item.getType() == Material.ZOMBIE_HEAD) {
                found++;
                String name = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(item.getItemMeta().displayName());
                assertFalse(name.contains("<"), name);
            }
        }
        assertEquals(2, found);
    }

    @Test
    void theMythicBridgeIsQuietWithoutMythicMobs() {
        LivingEntity z = spawn("crypt_ghoul");
        assertFalse(plugin.mythic().available());
        assertTrue(plugin.mythic().typeOf(z).isEmpty());
    }

    @Test
    void chaseOnlyTouchesMobsThatAskForIt() {
        PlayerMock a = player("Alice");
        LivingEntity ghoul = spawn("crypt_ghoul"); // aggro range, no chase
        ghoul.teleport(new Location(world, 8, 64, 5));
        new ChaseTask(mobs, System::currentTimeMillis).step(mobs.tracked(ghoul).orElseThrow());
        assertEquals(a, ((org.bukkit.entity.Mob) ghoul).getTarget());
        PlayerMock far = player("Far");
        far.setLocation(new Location(world, 400, 64, 400));
        ghoul.teleport(new Location(world, 400, 64, 410));
        ((org.bukkit.entity.Mob) ghoul).setTarget(null);
        new ChaseTask(mobs, System::currentTimeMillis).step(mobs.tracked(ghoul).orElseThrow());
        assertEquals(far, ((org.bukkit.entity.Mob) ghoul).getTarget(), "picks the nearest player in range");
    }
}
