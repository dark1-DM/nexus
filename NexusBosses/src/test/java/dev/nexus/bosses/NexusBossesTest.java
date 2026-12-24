package dev.nexus.bosses;

import dev.nexus.core.NexusCore;
import dev.nexus.loot.LootService;
import dev.nexus.loot.NexusLoot;
import dev.nexus.mobs.MobKilledEvent;
import dev.nexus.mobs.MobService;
import dev.nexus.mobs.NexusMobs;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusBossesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusBosses plugin;
    private MobService mobs;
    private LootService loot;
    private BossService service;
    private World world;
    // Starts at real time: the plugin purges kills older than keepKillsDays on enable, and a 1970 timestamp would be purged mid-test.
    private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusLoot.class);
        MockBukkit.load(NexusMobs.class);
        plugin = MockBukkit.load(NexusBosses.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        mobs = server.getServicesManager().load(MobService.class);
        loot = server.getServicesManager().load(LootService.class);
        // a second service with a clock the test controls; the plugin's own one stays out of the way
        BossStore store;
        try {
            store = plugin.service().store();
        } catch (RuntimeException e) {
            throw e;
        }
        service = new BossService(plugin, core, store, mobs, loot, plugin.messages(), plugin.service().settings(), clock::get, new Random(7));
        service.update(plugin.service().settings(), plugin.service().definitions());
        server.getPluginManager().registerEvents(service, plugin);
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
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    /** Runs ticks and waits for the database threads until the condition holds (rewards take several hops between threads). */
    private void until(java.util.function.BooleanSupplier condition) {
        long end = System.currentTimeMillis() + 8000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            core.database().awaitQueued(1000);
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(15);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        assertTrue(condition.getAsBoolean(), "condition was not reached in time");
    }

    private PlayerMock player(String name) {
        PlayerMock p = server.addPlayer(name);
        p.setLocation(new Location(world, 5, 64, 5));
        return p;
    }

    private Location at() {
        return new Location(world, 5, 64, 5);
    }

    private void hit(PlayerMock p, LivingEntity boss, double amount) {
        DamageSource src = DamageSource.builder(DamageType.PLAYER_ATTACK).withCausingEntity(p).withDirectEntity(p).build();
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(p, boss, EntityDamageEvent.DamageCause.ENTITY_ATTACK, src, amount));
    }

    private void die(LivingEntity boss) {
        server.getPluginManager().callEvent(new EntityDeathEvent(boss, DamageSource.builder(DamageType.GENERIC).build(), new ArrayList<>()));
    }

    // ------------------------------------------------------------------ loading

    @Test
    void pluginLoadsRegistersItsMobsLootTablesAndCommand() {
        assertTrue(plugin.problems().isEmpty(), plugin.problems().toString());
        assertEquals(2, plugin.service().definitions().size());
        assertTrue(mobs.definition("boss-grave_warden").isPresent());
        assertTrue(mobs.definition("boss-grave_warden-bone_servant").isPresent());
        assertNotNull(loot.table("boss-top"));
        assertNotNull(server.getCommandMap().getCommand("boss"));
    }

    @Test
    void mobsKeepBossDefinitionsAcrossAMobsReload() {
        mobs.update(mobs.settings(), java.util.Map.of());
        assertTrue(mobs.definition("boss-crypt_keeper").isPresent());
    }

    // ------------------------------------------------------------------ spawning

    @Test
    void spawnCreatesAFightTagsTheEntityAndStoresTheState() {
        var r = service.spawn("crypt_keeper", at());
        assertTrue(r.ok(), r.status().toString());
        assertEquals("crypt_keeper", r.key());
        assertTrue(service.fight("crypt_keeper").isPresent());
        assertEquals(1, mobs.alive("boss-crypt_keeper"));
        settle();
        var st = service.state("crypt_keeper").orElseThrow();
        assertEquals(BossStore.State.ALIVE, st.status());
        assertEquals(r.entity().getUniqueId().toString(), st.entity());
    }

    @Test
    void aSecondSpawnOfTheSameBossIsRefused() {
        assertTrue(service.spawn("crypt_keeper", at()).ok());
        assertEquals(BossService.Status.ALREADY_ALIVE, service.spawn("crypt_keeper", at()).status());
        assertEquals(BossService.Status.UNKNOWN, service.spawn("nobody", at()).status());
    }

    @Test
    void instanceBossesGetTheirOwnKeyAndAreNotStored() {
        var a = service.spawn("crypt_keeper", at(), "run1", 1.0, 1.0);
        var b = service.spawn("crypt_keeper", at(), "run2", 1.0, 1.0);
        assertTrue(a.ok() && b.ok());
        assertEquals("crypt_keeper@run1", a.key());
        settle();
        assertTrue(service.state("crypt_keeper@run1").isEmpty());
        assertEquals(2, service.fights().size());
    }

    @Test
    void healthScaleChangesTheBossesHealth() {
        var r = service.spawn("crypt_keeper", at(), "run", 2.0, 1.0);
        assertEquals(640.0, r.entity().getAttribute(Attribute.MAX_HEALTH).getBaseValue(), 0.01);
        assertEquals(2.0, service.fight("crypt_keeper@run").orElseThrow().healthScale, 0.001);
    }

    @Test
    void theNumberOfLivingBossesIsLimited() {
        BossSettings s = plugin.service().settings();
        BossSettings tight = new BossSettings(s.tickTicks(), 1, s.maxZones(), s.saveLedgerSeconds(), s.respawnCheckSeconds(), s.reconcileSeconds(),
                s.lostRespawnSeconds(), s.keepKillsDays(), s.announceTop(), s.deliverOnJoin(), false, false, s.notificationsCategory(), "");
        service.update(tight, plugin.service().definitions());
        assertTrue(service.spawn("crypt_keeper", at(), "a", 1, 1).ok());
        assertEquals(BossService.Status.LIMIT, service.spawn("grave_warden", at()).status());
    }

    // ------------------------------------------------------------------ kills, ranking, rewards

    @Test
    void aKillIsRankedStoredAndRewardedExactlyOnce() throws Exception {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        var boss = service.spawn("crypt_keeper", at()).entity();
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        f.presenceMs.put(a.getUniqueId(), 60_000L);
        f.presenceMs.put(b.getUniqueId(), 60_000L);
        hit(a, boss, 120);
        hit(b, boss, 60);
        clock.addAndGet(30_000);
        List<BossKilledEvent> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(BossKilledEvent e) {
                seen.add(e);
            }
        }, plugin);
        die(boss);
        until(() -> service.rewardsGiven() == 2);
        assertEquals(1, seen.size());
        var ranking = seen.get(0).ranking();
        assertEquals("Alice", ranking.get(0).name());
        assertEquals(1, ranking.get(0).rank());
        assertEquals("boss-high", ranking.get(0).table());
        assertEquals("boss-common", ranking.get(1).table());
        assertTrue(service.fight("crypt_keeper").isEmpty());
        assertEquals(1, service.killsHandled());
        var rows = service.store().rowsOf(seen.get(0).killId());
        assertEquals(2, rows.size());
        assertTrue(rows.stream().allMatch(BossStore.Row::claimed), "online players were paid at once");
        assertEquals(2, service.rewardsGiven());
        assertEquals(30_000, seen.get(0).durationMs());
        // handing out again changes nothing
        rows.forEach(service::deliver);
        settle();
        server.getScheduler().performTicks(5);
        settle();
        assertEquals(2, service.rewardsGiven());
        assertEquals(0, service.store().unclaimedCount());
    }

    @Test
    void aStatusOfWaitingWithARespawnTimerIsStoredAfterTheKill() {
        PlayerMock a = player("Alice");
        var boss = service.spawn("grave_warden", at()).entity();
        service.fight("grave_warden").orElseThrow().presenceMs.put(a.getUniqueId(), 60_000L);
        hit(a, boss, 900);
        die(boss);
        settle();
        var st = service.state("grave_warden").orElseThrow();
        assertEquals(BossStore.State.WAITING, st.status());
        assertEquals(clock.get() + 120 * 60_000L, st.nextSpawn());
        assertTrue(service.lastKill("grave_warden").isPresent());
    }

    @Test
    void leechesGetNothingAndAreListedWithAReason() throws Exception {
        PlayerMock a = player("Alice");
        PlayerMock leech = player("Leech");
        PlayerMock late = player("Late");
        var boss = service.spawn("crypt_keeper", at()).entity();
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        f.presenceMs.put(a.getUniqueId(), 60_000L);
        f.presenceMs.put(leech.getUniqueId(), 60_000L);
        f.presenceMs.put(late.getUniqueId(), 2_000L);
        hit(a, boss, 200);
        hit(leech, boss, 3);
        hit(late, boss, 100);
        List<BossKilledEvent> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(BossKilledEvent e) {
                seen.add(e);
            }
        }, plugin);
        die(boss);
        until(() -> service.rewardsGiven() == 1);
        var by = new java.util.HashMap<String, Ranking.Entry>();
        seen.get(0).ranking().forEach(e -> by.put(e.name(), e));
        assertEquals(Ranking.Reason.OK, by.get("Alice").reason());
        assertEquals(Ranking.Reason.TOO_LITTLE_DAMAGE, by.get("Leech").reason());
        assertEquals(Ranking.Reason.TOO_LITTLE_PRESENCE, by.get("Late").reason());
        assertEquals(1, service.rewardsGiven());
        assertEquals(2, service.refusedForLeeching());
        assertEquals(0, service.store().unclaimedCount());
    }

    @Test
    void anOfflinePlayersRewardWaitsAndIsGivenOnJoin() throws Exception {
        PlayerMock a = player("Alice");
        var boss = service.spawn("crypt_keeper", at()).entity();
        service.fight("crypt_keeper").orElseThrow().presenceMs.put(a.getUniqueId(), 60_000L);
        hit(a, boss, 200);
        a.disconnect();
        die(boss);
        settle();
        // the kill row is written a few thread hops after the death
        until(() -> {
            try {
                return service.store().unclaimedCount() == 1;
            } catch (java.sql.SQLException e) {
                throw new AssertionError(e);
            }
        });
        assertEquals(0, service.rewardsGiven());
        PlayerMock back = new PlayerMock(server, "Alice", a.getUniqueId());
        server.addPlayer(back);
        until(() -> plugin.service().rewardsGiven() + service.rewardsGiven() >= 1);
        assertEquals(1, plugin.service().rewardsGiven() + service.rewardsGiven());
        assertEquals(0, service.store().unclaimedCount());
        assertNotNull(back);
    }

    @Test
    void aMissingRewardTableKeepsTheRowUnclaimed() throws Exception {
        PlayerMock a = player("Alice");
        var kill = new BossStore.Kill("k1", "crypt_keeper", "crypt_keeper", clock.get(), 1000, 1, "Alice", "");
        service.store().recordKill(kill, List.of(new BossStore.Row("k1", a.getUniqueId(), "Alice", 50, 30, 1, "OK", "no-such-table", false)));
        service.deliver(service.store().rowsOf("k1").get(0));
        settle();
        assertEquals(1, service.store().unclaimedCount());
        assertEquals(0, service.rewardsGiven());
    }

    @Test
    void recordingTheSameKillTwiceIsRefused() throws Exception {
        // Real time, not the test clock: the plugin purges old kills asynchronously on enable, and a kill stamped
        // 1970 is "old" and can be deleted between the two calls below.
        var kill = new BossStore.Kill("dup", "crypt_keeper", "crypt_keeper", System.currentTimeMillis(), 1000, 0, "", "");
        assertTrue(service.store().recordKill(kill, List.of()));
        assertFalse(service.store().recordKill(kill, List.of()));
        assertEquals(1, service.store().killCount("crypt_keeper"));
    }

    @Test
    void claimsAreAtomic() throws Exception {
        PlayerMock a = player("Alice");
        var kill = new BossStore.Kill("c1", "crypt_keeper", "crypt_keeper", clock.get(), 1000, 1, "Alice", "");
        service.store().recordKill(kill, List.of(new BossStore.Row("c1", a.getUniqueId(), "Alice", 50, 30, 1, "OK", "boss-high", false)));
        var results = new java.util.concurrent.CopyOnWriteArrayList<Boolean>();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        for (int i = 0; i < 8; i++) {
            pool.submit(() -> {
                try {
                    results.add(service.store().claim("c1", a.getUniqueId()));
                } catch (java.sql.SQLException e) {
                    results.add(false);
                }
            });
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(1, results.stream().filter(b -> b).count());
    }

    @Test
    void killProgressIsReportedForQuests() {
        List<String> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(dev.nexus.core.progress.NexusProgressEvent e) {
                seen.add(e.key());
            }
        }, plugin);
        PlayerMock a = player("Alice");
        var boss = service.spawn("crypt_keeper", at()).entity();
        service.fight("crypt_keeper").orElseThrow().presenceMs.put(a.getUniqueId(), 60_000L);
        hit(a, boss, 200);
        die(boss);
        settle();
        assertTrue(seen.stream().anyMatch(s -> s.equalsIgnoreCase("boss.kill.crypt_keeper")), seen.toString());
        assertTrue(seen.stream().anyMatch(s -> s.equalsIgnoreCase("boss.kill")), seen.toString());
    }

    // ------------------------------------------------------------------ phases, arena rules

    @Test
    void phasesAdvanceWithHealthAndNeverGoBack() {
        PlayerMock a = player("Alice");
        var boss = service.spawn("grave_warden", at()).entity();
        BossFight f = service.fight("grave_warden").orElseThrow();
        assertEquals(0, f.phase());
        double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
        boss.setHealth(max * 0.6);
        clock.addAndGet(500);
        service.tick();
        assertEquals(1, f.phase());
        boss.setHealth(max);
        clock.addAndGet(500);
        service.tick();
        assertEquals(1, f.phase(), "healing does not undo a phase");
        boss.setHealth(max * 0.2);
        clock.addAndGet(500);
        service.tick();
        assertEquals(2, f.phase());
        assertNotNull(a);
    }

    @Test
    void aTimedPhaseStartsAfterItsSeconds() {
        YamlConfigHelper.withTimedPhase(service, mobs, plugin);
        var boss = service.spawn("timed", at()).entity();
        BossFight f = service.fight("timed").orElseThrow();
        clock.addAndGet(9_000);
        service.tick();
        assertEquals(0, f.phase());
        clock.addAndGet(2_000);
        service.tick();
        assertEquals(1, f.phase());
        assertNotNull(boss);
    }

    @Test
    void presenceOnlyCountsPlayersInsideTheArena() {
        PlayerMock near = player("Near");
        PlayerMock far = server.addPlayer("Far");
        far.setLocation(new Location(world, 500, 64, 500));
        service.spawn("crypt_keeper", at());
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        for (int i = 0; i < 4; i++) {
            clock.addAndGet(500);
            service.tick();
        }
        assertEquals(2, f.presenceSeconds(near.getUniqueId()));
        assertEquals(0, f.presenceSeconds(far.getUniqueId()));
    }

    @Test
    void aBossWithNobodyNearResetsAfterTheEvadeTime() {
        PlayerMock a = player("Alice");
        var boss = service.spawn("crypt_keeper", at()).entity();
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        hit(a, boss, 100);
        boss.setHealth(100);
        f.restored.put(a.getUniqueId(), 100.0);
        a.setLocation(new Location(world, 900, 64, 900));
        clock.addAndGet(500);
        service.tick();
        clock.addAndGet(41_000);
        service.tick();
        assertEquals(boss.getAttribute(Attribute.MAX_HEALTH).getValue(), boss.getHealth(), 0.01);
        assertTrue(f.restored.isEmpty());
        assertTrue(mobs.tracked(boss).orElseThrow().damage().isEmpty());
    }

    @Test
    void aBossPulledTooFarIsSentBackToItsSpot() {
        var boss = service.spawn("crypt_keeper", at()).entity();
        boss.teleport(new Location(world, 5 + 80, 64, 5));
        clock.addAndGet(500);
        service.tick();
        assertEquals(5.0, boss.getLocation().getX(), 0.5);
    }

    @Test
    void aBossInItsInvulnerableSecondsTakesNoDamage() {
        var boss = service.spawn("grave_warden", at()).entity();
        BossFight f = service.fight("grave_warden").orElseThrow();
        f.invulnerableUntil = clock.get() + 5000;
        EntityDamageEvent e = new EntityDamageEvent(boss, EntityDamageEvent.DamageCause.CUSTOM, DamageSource.builder(DamageType.GENERIC).build(), 10);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
    }

    // ------------------------------------------------------------------ abilities

    @Test
    void slamHurtsPlayersInsideTheRingAfterItsWindupOnly() {
        PlayerMock in = player("In");
        PlayerMock out = server.addPlayer("Out");
        out.setLocation(new Location(world, 5 + 20, 64, 5));
        var boss = service.spawn("crypt_keeper", at()).entity();
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        BossDefinition.Ability slam = new BossDefinition.Ability(BossDefinition.AbilityType.SLAM, 8, 20, 5, 6, 1, "", 5, 1.0);
        Abilities ab = new Abilities(mobs, new Random(1), 6);
        double before = in.getHealth();
        ab.start(f, boss, slam, List.of(in, out), clock.get());
        assertEquals(1, f.pending.size());
        assertEquals(before, in.getHealth(), 0.001, "nothing lands during the warning");
        ab.runPending(f, clock.get() + 100);
        assertEquals(1, f.pending.size());
        ab.runPending(f, clock.get() + 1000);
        assertTrue(f.pending.isEmpty());
        assertTrue(in.getHealth() < before, "the player inside took damage");
        assertEquals(20.0, out.getHealth(), 0.001, "the player outside did not");
    }

    @Test
    void summonRespectsTheAddLimit() {
        PlayerMock a = player("Alice");
        var boss = service.spawn("crypt_keeper", at()).entity();
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        Abilities ab = new Abilities(mobs, new Random(1), 6);
        BossDefinition.Ability summon = new BossDefinition.Ability(BossDefinition.AbilityType.SUMMON, 10, 0, 5, 0, 5, "grave_ghoul", 5, 1);
        for (int i = 0; i < 4; i++) {
            ab.start(f, boss, summon, List.of(a), clock.get());
        }
        assertEquals(f.def.maxAdds(), f.adds.size());
        assertEquals(f.def.maxAdds(), mobs.alive("boss-crypt_keeper-grave_ghoul"));
        assertEquals(f.def.maxAdds(), ab.clearAdds(f));
    }

    @Test
    void hazardZonesAreCappedAndExpire() {
        PlayerMock a = player("Alice");
        var boss = service.spawn("crypt_keeper", at()).entity();
        BossFight f = service.fight("crypt_keeper").orElseThrow();
        Abilities ab = new Abilities(mobs, new Random(1), 2);
        BossDefinition.Ability hz = new BossDefinition.Ability(BossDefinition.AbilityType.HAZARD, 10, 20, 3, 4, 1, "", 3, 1);
        for (int i = 0; i < 5; i++) {
            ab.start(f, boss, hz, List.of(a), clock.get());
        }
        assertEquals(2, f.zones.size());
        double hp = a.getHealth();
        ab.tickZones(f, (LivingEntity) boss, clock.get() + 800);
        assertEquals(hp, a.getHealth(), 0.001, "the zone is still being drawn");
        ab.tickZones(f, (LivingEntity) boss, clock.get() + 1200);
        assertTrue(a.getHealth() < hp);
        ab.tickZones(f, (LivingEntity) boss, clock.get() + 10_000);
        assertTrue(f.zones.isEmpty());
    }

    @Test
    void aBrokenAbilityDoesNotStopTheTick() {
        PlayerMock a = player("Alice");
        service.spawn("crypt_keeper", at());
        service.spawn("grave_warden", at(), "x", 1, 1);
        for (int i = 0; i < 40; i++) {
            clock.addAndGet(500);
            service.tick();
        }
        assertEquals(2, service.fights().size());
        assertNotNull(a);
    }

    // ------------------------------------------------------------------ recovery, respawn

    @Test
    void cancelRemovesTheBossWithoutRewardsAndSchedulesARespawn() {
        PlayerMock a = player("Alice");
        var boss = service.spawn("grave_warden", at()).entity();
        hit(a, boss, 100);
        assertTrue(service.cancel("grave_warden", 7));
        settle();
        assertTrue(service.fight("grave_warden").isEmpty());
        assertEquals(0, service.killsHandled());
        var st = service.state("grave_warden").orElseThrow();
        assertEquals(BossStore.State.WAITING, st.status());
        assertEquals(clock.get() + 7 * 60_000L, st.nextSpawn());
        assertFalse(service.cancel("grave_warden", 7));
    }

    @Test
    void aWaitingBossComesBackWhenItsTimerRunsOut() {
        service.spawn("grave_warden", at());
        service.cancel("grave_warden", 10);
        service.respawnTick();
        assertTrue(service.fight("grave_warden").isEmpty(), "too early");
        clock.addAndGet(11 * 60_000L);
        service.respawnTick();
        assertTrue(service.fight("grave_warden").isPresent());
    }

    @Test
    void scheduleNeedsASpawnPoint() {
        assertFalse(service.schedule("crypt_keeper", 5), "an instance-only boss has no spawn point");
        service.setSpawnPoint("crypt_keeper", at());
        assertTrue(service.schedule("crypt_keeper", 5));
        assertEquals(BossStore.State.WAITING, service.state("crypt_keeper").orElseThrow().status());
    }

    @Test
    void aWorldBossThatVanishedFromALoadedChunkComesBack() {
        var boss = service.spawn("grave_warden", at()).entity();
        boss.remove();
        world.getChunkAt(at());
        service.reconcile();
        assertTrue(service.fight("grave_warden").isEmpty());
        var st = service.state("grave_warden").orElseThrow();
        assertEquals(BossStore.State.WAITING, st.status());
        assertEquals(clock.get() + 20_000, st.nextSpawn());
    }

    @Test
    void aSecondEntityOfTheSameBossIsRemovedWhenFound() {
        var boss = service.spawn("grave_warden", at()).entity();
        var copy = world.spawn(at(), org.bukkit.entity.WitherSkeleton.class);
        copy.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "boss-key"), org.bukkit.persistence.PersistentDataType.STRING, "grave_warden");
        copy.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "boss-id"), org.bukkit.persistence.PersistentDataType.STRING, "grave_warden");
        assertFalse(service.adopt(copy));
        assertFalse(copy.isValid());
        assertTrue(boss.isValid());
    }

    @Test
    void anInstanceBossLeftBehindIsRemoved() {
        var orphan = world.spawn(at(), org.bukkit.entity.Zombie.class);
        orphan.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "boss-key"), org.bukkit.persistence.PersistentDataType.STRING, "crypt_keeper@gone");
        orphan.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "boss-id"), org.bukkit.persistence.PersistentDataType.STRING, "crypt_keeper");
        assertFalse(service.adopt(orphan));
        assertFalse(orphan.isValid());
    }

    @Test
    void aStandingBossIsAdoptedWithItsSavedLedger() throws Exception {
        PlayerMock a = player("Alice");
        var boss = service.spawn("grave_warden", at()).entity();
        service.fight("grave_warden").orElseThrow().restored.put(a.getUniqueId(), 77.0);
        service.fight("grave_warden").orElseThrow().presenceMs.put(a.getUniqueId(), 33_000L);
        service.flush();
        // a fresh service finds the entity and the saved row, as after a restart
        BossService fresh = new BossService(plugin, core, service.store(), mobs, loot, plugin.messages(), service.settings(), clock::get, new Random(1));
        fresh.update(service.settings(), service.definitions());
        fresh.load();
        BossFight f = fresh.fight("grave_warden").orElseThrow();
        assertEquals(boss.getUniqueId(), f.entity());
        assertEquals(77.0, f.restored.get(a.getUniqueId()), 0.01);
        assertEquals(33, f.presenceSeconds(a.getUniqueId()));
    }

    @Test
    void firstStartCreatesAWaitingRowForBossesWithAnEnabledSpawn() throws Exception {
        var defs = new java.util.HashMap<>(service.definitions());
        BossDefinition gw = defs.get("grave_warden");
        BossDefinition enabled = new BossDefinition(gw.id(), gw.display(), gw.icon(), gw.mob(), gw.adds(), gw.barColor(), gw.barStyle(), gw.arena(), gw.leash(),
                gw.evadeSeconds(), gw.regenAfterSeconds(), gw.enrageAfterSeconds(), gw.enrageScale(), gw.antiLeech(), gw.rewards(),
                new BossDefinition.Spawn(true, "world", 0, 80, 0, 30), gw.event(), gw.maxAdds(), gw.phases());
        defs.put("grave_warden", enabled);
        BossService fresh = new BossService(plugin, core, service.store(), mobs, loot, plugin.messages(), service.settings(), clock::get, new Random(1));
        fresh.update(service.settings(), defs);
        fresh.load();
        settle();
        var st = fresh.state("grave_warden").orElseThrow();
        assertEquals(BossStore.State.WAITING, st.status());
        fresh.respawnTick();
        assertTrue(fresh.fight("grave_warden").isEmpty(), "the first spawn waits a few seconds");
        clock.addAndGet(6000);
        fresh.respawnTick();
        assertTrue(fresh.fight("grave_warden").isPresent());
    }

    // ------------------------------------------------------------------ commands and menus

    @Test
    void commandsWorkForAnAdmin() {
        PlayerMock admin = player("Admin");
        admin.addAttachment(plugin, "nexusbosses.spawn", true);
        admin.addAttachment(plugin, "nexusbosses.admin", true);
        admin.performCommand("boss spawn crypt_keeper");
        assertTrue(plugin.service().fight("crypt_keeper").isPresent());
        admin.performCommand("boss kill crypt_keeper");
        assertTrue(plugin.service().fight("crypt_keeper").isEmpty());
        admin.performCommand("boss list");
        admin.performCommand("boss info grave_warden");
        admin.performCommand("boss schedule grave_warden 5");
        admin.performCommand("boss reload");
        assertEquals(2, plugin.service().definitions().size());
    }

    @Test
    void spawnNeedsItsPermission() {
        PlayerMock p = player("Plain");
        p.performCommand("boss spawn crypt_keeper");
        assertTrue(plugin.service().fight("crypt_keeper").isEmpty());
    }

    @Test
    void theOverviewMenuListsEveryBossAndOpensARanking() {
        PlayerMock p = player("Viewer");
        p.performCommand("boss");
        assertNotNull(p.getOpenInventory().getTopInventory());
        assertTrue(p.getOpenInventory().getTopInventory().getHolder() instanceof dev.nexus.bosses.menu.BossListMenu);
    }

    @Test
    void liveRankingShowsDamageMostFirst() {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        var boss = service.spawn("crypt_keeper", at()).entity();
        hit(a, boss, 10);
        hit(b, boss, 40);
        var live = service.liveRanking("crypt_keeper");
        assertEquals(b.getUniqueId(), live.get(0).getKey());
        assertEquals(a.getUniqueId(), live.get(1).getKey());
    }

    @Test
    void anEntityLeftOnDiskByACrashDoesNotRaiseABossThatDied() {
        BossService.SpawnResult r = service.spawn("grave_warden", at());
        assertTrue(r.ok(), String.valueOf(r.status()));
        LivingEntity stale = (LivingEntity) server.getEntity(r.entity().getUniqueId());
        // the boss is removed and its state becomes WAITING, as after a kill; the stale entity is what a crashed server still has on disk
        assertTrue(service.cancel(r.key(), 5));
        settle();
        assertTrue(service.fight("grave_warden").isEmpty());
        assertFalse(service.adopt(stale));
        assertTrue(service.fight("grave_warden").isEmpty(), "the dead boss stays dead");
        assertEquals(BossStore.State.WAITING, service.state("grave_warden").orElseThrow().status());
    }

    @Test
    void theEntityThatTheStateNamesIsAdoptedAfterARestart() {
        BossService.SpawnResult r = service.spawn("grave_warden", at());
        assertTrue(r.ok());
        LivingEntity entity = (LivingEntity) server.getEntity(r.entity().getUniqueId());
        settle();
        // a new service instance on the same database, as after a restart
        BossService restarted = new BossService(plugin, core, plugin.service().store(), mobs, loot, plugin.messages(), plugin.service().settings(), clock::get, new Random(9));
        restarted.update(plugin.service().settings(), plugin.service().definitions());
        try {
            restarted.load();
        } catch (java.sql.SQLException e) {
            fail(e);
        }
        assertTrue(restarted.fight("grave_warden").isPresent(), "load() finds the boss in the world");
        assertEquals(entity.getUniqueId(), restarted.fight("grave_warden").orElseThrow().entity());
    }
}
