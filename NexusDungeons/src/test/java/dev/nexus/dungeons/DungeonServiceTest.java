package dev.nexus.dungeons;

import dev.nexus.bosses.BossDefinition;
import dev.nexus.bosses.BossKilledEvent;
import dev.nexus.bosses.NexusBosses;
import dev.nexus.bosses.Ranking;
import dev.nexus.core.NexusCore;
import dev.nexus.instances.NexusInstances;
import dev.nexus.loot.NexusLoot;
import dev.nexus.mobs.NexusMobs;
import dev.nexus.structures.NexusStructures;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityDamageEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class DungeonServiceTest {

    private ServerMock server;
    private NexusCore core;
    private NexusDungeons plugin;
    private DungeonService service;
    private DungeonStore store;
    private World world;
    private final AtomicLong clock = new AtomicLong(1_800_000_000_000L);

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusLoot.class);
        MockBukkit.load(NexusMobs.class);
        MockBukkit.load(NexusStructures.class);
        MockBukkit.load(NexusInstances.class);
        MockBukkit.load(NexusBosses.class);
        plugin = MockBukkit.load(NexusDungeons.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        store = plugin.service().store();
        service = new DungeonService(plugin, core, store, server.getServicesManager().load(dev.nexus.instances.InstanceManager.class),
                server.getServicesManager().load(dev.nexus.structures.StructureService.class),
                server.getServicesManager().load(dev.nexus.bosses.BossService.class), server.getServicesManager().load(dev.nexus.mobs.MobService.class),
                server.getServicesManager().load(dev.nexus.loot.LootService.class), plugin.messages(), plugin.service().settings(), clock::get, new Random(3), "test-server");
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

    private int pending() {
        try {
            return store.pendingCount();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private String stateOf(String run) {
        try {
            return store.run(run).orElseThrow().state();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private PlayerMock player(String name) {
        PlayerMock p = server.addPlayer(name);
        p.setLocation(new Location(world, 5, 64, 5));
        return p;
    }

    private DungeonDefinition define(String id, String yaml) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(yaml);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        List<String> errors = new ArrayList<>();
        DungeonDefinition d = DungeonDefinition.from(id, y, errors);
        assertTrue(errors.isEmpty(), errors.toString());
        Map<String, DungeonDefinition> all = new HashMap<>(service.definitions());
        all.put(d.id(), d);
        service.update(service.settings(), all);
        return d;
    }

    private static final String BASE = """
            entrance: dungeon_entrance
            boss-room: dungeon_boss
            boss: crypt_keeper
            rooms: {min: 1, max: 1, pool: [ {template: crypt_room} ]}
            """;

    /** A run that is already active, built by hand: one room that is the boss room. */
    private DungeonRun activeRun(DungeonDefinition d, PlayerMock... players) throws SQLException {
        DungeonRun run = new DungeonRun(UUID.randomUUID().toString(), d, d.difficulty(null), 1L, players[0].getUniqueId(), clock.get());
        List<UUID> ids = new ArrayList<>();
        for (PlayerMock p : players) {
            run.members.put(p.getUniqueId(), new DungeonRun.Member(p.getUniqueId(), p.getName(), run.difficulty.lives()));
            ids.add(p.getUniqueId());
        }
        store.beginRun(new DungeonStore.RunRow(run.id, d.id(), run.difficulty.id(), "test-server", run.leader, ids, DungeonStore.PREPARING, "", 1L, clock.get(), 0, 0, Map.of()), d.keys());
        store.activate(run.id, "inst");
        DungeonLayout.RoomPlan plan = new DungeonLayout.RoomPlan(0, "dungeon_boss", "boss", 0, 0, 0, 0, 17, 8, 17, List.of());
        DungeonRun.RoomState room = new DungeonRun.RoomState(plan, DungeonDefinition.RoomSettings.PLAIN, true);
        room.checkpoint = new Location(world, 8.5, 64, 4.5);
        run.rooms.add(room);
        run.plan = new DungeonLayout.Plan(List.of(plan), List.of(), List.of());
        run.world = world;
        run.phase = DungeonRun.Phase.ACTIVE;
        run.startedAt = clock.get();
        service.adopt(run);
        return run;
    }

    private void kill(PlayerMock p) {
        p.setHealth(1);
        server.getPluginManager().callEvent(new EntityDamageEvent(p, EntityDamageEvent.DamageCause.VOID, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.OUT_OF_WORLD).build(), 50));
    }

    // ------------------------------------------------------------------ starting

    @Test
    void theSampleDungeonIsLoadedAndConsistent() {
        assertTrue(service.definition("crypt").isPresent());
        assertEquals(List.of(), service.problems(service.definition("crypt").get()));
        assertTrue(plugin.problems().isEmpty(), plugin.problems().toString());
    }

    @Test
    void aDungeonWithMissingPiecesIsReported() {
        DungeonDefinition d = define("broken", BASE.replace("dungeon_entrance", "nowhere").replace("crypt_keeper", "nobody"));
        List<String> problems = service.problems(d);
        assertTrue(problems.stream().anyMatch(p -> p.contains("nowhere")));
        assertTrue(problems.stream().anyMatch(p -> p.contains("nobody")));
    }

    @Test
    void createIsRefusedForUnknownThingsAndMissingKeys() {
        PlayerMock p = player("Alice");
        assertEquals(DungeonService.Status.UNKNOWN, service.create(p, "nope", "normal").status());
        assertEquals(DungeonService.Status.NO_DIFFICULTY, service.create(p, "crypt", "impossible").status());
        DungeonDefinition keyed = define("keyed", BASE + "keys: 1\n");
        var r = service.create(p, "keyed", null);
        assertEquals(DungeonService.Status.NO_KEYS, r.status());
        assertTrue(service.runs().isEmpty());
    }

    @Test
    void createIsRefusedWhenTheServerIsFullOrTheDungeonBroken() {
        PlayerMock p = player("Alice");
        define("broken", BASE.replace("crypt_keeper", "nobody"));
        assertEquals(DungeonService.Status.BROKEN, service.create(p, "broken", null).status());
    }

    @Test
    void aLockedOutPlayerCannotStartAgain() throws SQLException {
        PlayerMock p = player("Alice");
        define("daily", BASE + "lockout: {type: daily, clears: 1}\n");
        String window = LockoutWindow.key(DungeonDefinition.LockoutType.DAILY, clock.get());
        store.beginRun(new DungeonStore.RunRow("old", "daily", "normal", "test-server", p.getUniqueId(), List.of(p.getUniqueId()), DungeonStore.PREPARING, "", 1, 1, 0, 0, Map.of()), 0);
        store.activate("old", "i");
        store.complete("old", "daily", "normal", clock.get(), 1000, Map.of(p.getUniqueId(), "Alice"), window, "");
        assertEquals(DungeonService.Status.LOCKED, service.create(p, "daily", null).status());
        clock.addAndGet(86_400_000L);
        assertNotEquals(DungeonService.Status.LOCKED, service.create(p, "daily", null).status());
    }

    @Test
    void aRunThatCannotBuildItsInstanceIsAbortedAndTheKeyComesBack() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonDefinition d = define("keyed", BASE + "keys: 1\ninstance: no-such-template\n");
        service.grantKeys(p.getUniqueId(), "keyed", 1);
        var r = service.create(p, "keyed", null);
        assertTrue(r.ok(), r.status() + " " + r.detail());
        until(() -> service.abortedRuns() == 1);
        until(() -> service.runs().isEmpty());
        assertEquals(1, service.keys(p.getUniqueId(), "keyed"));
        assertEquals(1, service.refundedKeys());
        assertTrue(store.unfinishedOf("test-server").isEmpty());
    }

    // ------------------------------------------------------------------ lives

    @Test
    void lethalDamageCostsALifeAndMovesThePlayerToTheCheckpoint() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonDefinition d = define("lives", BASE);
        DungeonRun run = activeRun(d, p);
        kill(p);
        assertEquals(2, run.members.get(p.getUniqueId()).lives);
        assertEquals(8.5, p.getLocation().getX(), 0.01);
        assertTrue(p.getHealth() > 1);
    }

    @Test
    void protectionAfterReturningBlocksFurtherDamage() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonRun run = activeRun(define("lives", BASE), p);
        kill(p);
        kill(p);
        assertEquals(2, run.members.get(p.getUniqueId()).lives, "the second hit falls inside the protection time");
        clock.addAndGet(10_000);
        kill(p);
        assertEquals(1, run.members.get(p.getUniqueId()).lives);
    }

    @Test
    void theLastLifeMakesAMemberFallenAndARevivalStandsThemUp() throws SQLException {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        DungeonRun run = activeRun(define("lives", BASE), a, b);
        DungeonRun.Member bob = run.members.get(b.getUniqueId());
        bob.lives = 1;
        kill(b);
        assertTrue(bob.fallen);
        assertEquals(GameMode.SPECTATOR, b.getGameMode());
        // no item
        assertEquals(DungeonService.ReviveResult.NO_ITEM, service.revive(a, b));
        a.getInventory().addItem(service.reviveItem(1));
        assertEquals(DungeonService.ReviveResult.OK, service.revive(a, b));
        assertFalse(bob.fallen);
        assertEquals(GameMode.SURVIVAL, b.getGameMode());
        assertEquals(1, bob.lives);
        // the shard was used up, and a standing player cannot be revived
        assertEquals(DungeonService.ReviveResult.NOT_FALLEN, service.revive(a, b));
        assertFalse(a.getInventory().contains(service.reviveItem(1).getType()));
    }

    @Test
    void aRevivalNeedsTheTaggedItemNotJustTheMaterial() throws SQLException {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        DungeonRun run = activeRun(define("lives", BASE), a, b);
        run.members.get(b.getUniqueId()).fallen = true;
        a.getInventory().addItem(new org.bukkit.inventory.ItemStack(service.settings().reviveMaterial(), 5));
        assertEquals(DungeonService.ReviveResult.NO_ITEM, service.revive(a, b));
        assertEquals(DungeonService.ReviveResult.SELF, service.revive(a, a));
    }

    // ------------------------------------------------------------------ the end of a run

    private BossKilledEvent bossDown(DungeonRun run, PlayerMock... who) {
        List<Ranking.Entry> ranking = new ArrayList<>();
        int rank = 1;
        for (PlayerMock p : who) {
            ranking.add(new Ranking.Entry(p.getUniqueId(), p.getName(), 100, 30, rank++, "", Ranking.Reason.OK));
        }
        BossDefinition def = server.getServicesManager().load(dev.nexus.bosses.BossService.class).definition("crypt_keeper").orElseThrow();
        return new BossKilledEvent(def, "crypt_keeper@" + run.id, run.id, "kill-" + run.id, 1000, ranking);
    }

    @Test
    void killingTheBossCompletesTheRunOnceAndOwesEveryMemberOneReward() throws SQLException {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        DungeonDefinition d = define("clear", BASE + "lockout: {type: daily, clears: 1}\nrewards: {table: dungeon-clear}\n");
        DungeonRun run = activeRun(d, a, b);
        clock.addAndGet(65_000);
        server.getPluginManager().callEvent(bossDown(run, a, b));
        server.getPluginManager().callEvent(bossDown(run, a, b));
        until(() -> service.completedRuns() >= 1);
        until(() -> service.rewardsGiven() >= 2);
        settle();
        assertEquals(1, service.completedRuns());
        assertEquals(2, service.rewardsGiven());
        assertEquals(DungeonStore.COMPLETED, store.run(run.id).orElseThrow().state());
        assertEquals(65_000, store.recordOf("clear", "normal", a.getUniqueId()).orElseThrow().bestMs());
        String window = LockoutWindow.key(DungeonDefinition.LockoutType.DAILY, clock.get());
        assertEquals(1, store.clearsIn(a.getUniqueId(), "clear", window));
        assertEquals(0, store.pendingCount());
        assertTrue(run.completed);
    }

    @Test
    void aRewardOfAnOfflinePlayerWaitsAndIsGivenOnceOnJoin() throws SQLException {
        PlayerMock a = player("Alice");
        DungeonDefinition d = define("clear", BASE + "rewards: {table: dungeon-clear}\n");
        DungeonRun run = activeRun(d, a);
        UUID id = a.getUniqueId();
        a.disconnect();
        server.getPluginManager().callEvent(bossDown(run, a));
        until(() -> pending() == 1);
        assertEquals(0, service.rewardsGiven());
        PlayerMock back = new PlayerMock(server, "Alice", id);
        server.addPlayer(back);
        until(() -> service.rewardsGiven() == 1);
        settle();
        assertEquals(1, service.rewardsGiven());
        assertEquals(0, store.pendingCount());
    }

    @Test
    void aBossOfAnotherRunDoesNotEndThisOne() throws SQLException {
        PlayerMock a = player("Alice");
        DungeonRun run = activeRun(define("clear", BASE), a);
        BossDefinition def = server.getServicesManager().load(dev.nexus.bosses.BossService.class).definition("crypt_keeper").orElseThrow();
        server.getPluginManager().callEvent(new BossKilledEvent(def, "crypt_keeper@other", "other", "k", 1, List.of()));
        settle();
        assertEquals(0, service.completedRuns());
        assertEquals(DungeonRun.Phase.ACTIVE, run.phase);
    }

    @Test
    void theTimeLimitFailsTheRunWithoutARefund() throws SQLException {
        PlayerMock a = player("Alice");
        DungeonDefinition d = define("timed", BASE + "keys: 0\ntime-limit-minutes: 5\n");
        DungeonRun run = activeRun(d, a);
        run.endsAt = clock.get() + 300_000;
        clock.addAndGet(301_000);
        service.tick();
        until(() -> stateOf(run.id).equals(DungeonStore.FAILED));
        assertEquals(1, service.failedRuns());
        assertEquals(0, service.completedRuns());
    }

    @Test
    void aWipeEndsTheRun() throws SQLException {
        PlayerMock a = player("Alice");
        DungeonRun run = activeRun(define("wipe", BASE), a);
        run.members.get(a.getUniqueId()).fallen = true;
        service.tick();
        until(() -> stateOf(run.id).equals(DungeonStore.FAILED));
        assertEquals("wiped", run.endReason);
    }

    @Test
    void anAdminAbortReturnsKeysOnceAndLeavesNoRunBehind() throws SQLException {
        PlayerMock a = player("Alice");
        DungeonDefinition d = define("keyed", BASE + "keys: 1\n");
        service.grantKeys(a.getUniqueId(), "keyed", 1);
        DungeonRun run = activeRun(d, a);
        assertEquals(0, service.keys(a.getUniqueId(), "keyed"));
        assertTrue(service.abortRun(run.id));
        until(() -> service.runs().isEmpty());
        assertEquals(1, service.keys(a.getUniqueId(), "keyed"));
        assertFalse(service.abortRun(run.id));
        settle();
        assertEquals(1, service.keys(a.getUniqueId(), "keyed"));
    }

    // ------------------------------------------------------------------ crash recovery

    @Test
    void interruptedRunsOfThisServerAreAbortedAndRefundedExactlyOnce() throws SQLException {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        store.addKeys(a, "crypt", 1);
        store.addKeys(b, "crypt", 1);
        store.beginRun(new DungeonStore.RunRow("crashed", "crypt", "normal", "test-server", a, List.of(a, b), DungeonStore.PREPARING, "", 1, 1, 0, 0, Map.of()), 1);
        store.activate("crashed", "inst");
        store.beginRun(new DungeonStore.RunRow("elsewhere", "crypt", "normal", "other-server", a, List.of(a), DungeonStore.PREPARING, "", 1, 1, 0, 0, Map.of()), 0);
        assertEquals(0, store.keys(a, "crypt"));
        assertEquals(1, service.recover());
        assertEquals(1, store.keys(a, "crypt"));
        assertEquals(1, store.keys(b, "crypt"));
        assertEquals(0, service.recover());
        assertEquals(1, store.keys(a, "crypt"));
        assertEquals(DungeonStore.PREPARING, store.run("elsewhere").orElseThrow().state(), "another server's run is not touched");
    }

    @Test
    void twoServicesOnOneDatabaseShareTheLockout() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonDefinition d = define("daily", BASE + "lockout: {type: daily, clears: 1}\n");
        DungeonService second = new DungeonService(plugin, core, new DungeonStore(core.database()), null, null, null, null, null, plugin.messages(),
                service.settings(), clock::get, new Random(1), "other");
        second.update(service.settings(), Map.of("daily", d));
        String window = LockoutWindow.key(DungeonDefinition.LockoutType.DAILY, clock.get());
        store.beginRun(new DungeonStore.RunRow("x", "daily", "normal", "test-server", p.getUniqueId(), List.of(p.getUniqueId()), DungeonStore.PREPARING, "", 1, 1, 0, 0, Map.of()), 0);
        store.activate("x", "i");
        store.complete("x", "daily", "normal", clock.get(), 10, Map.of(p.getUniqueId(), "Alice"), window, "");
        assertTrue(second.lockedReason(p, d).isPresent());
        assertTrue(service.lockedReason(p, d).isPresent());
    }

    // ------------------------------------------------------------------ leaving

    @Test
    void leavingRemovesThePlayerFromTheRunAndTheInstanceList() throws SQLException {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        DungeonRun run = activeRun(define("leave", BASE), a, b);
        assertTrue(service.leave(a));
        assertTrue(run.members.get(a.getUniqueId()).left);
        assertTrue(service.runOf(a.getUniqueId()).isEmpty());
        assertTrue(service.runOf(b.getUniqueId()).isPresent());
        assertFalse(service.leave(a));
    }

    @Test
    void aMemberWhoStaysOfflineTooLongIsRemoved() throws SQLException {
        PlayerMock a = player("Alice");
        PlayerMock b = player("Bob");
        DungeonRun run = activeRun(define("grace", BASE + "rejoin-seconds: 60\n"), a, b);
        UUID id = b.getUniqueId();
        b.disconnect();
        service.tick();
        assertFalse(run.members.get(id).left);
        clock.addAndGet(30_000);
        service.tick();
        assertFalse(run.members.get(id).left, "still inside the grace time");
        clock.addAndGet(40_000);
        service.tick();
        assertTrue(run.members.get(id).left);
    }

    // ------------------------------------------------------------------ rooms

    /** A run with a plain clear room (two ghouls) in front of the boss room; positions are relative to the run origin (0, 64, 0). */
    private DungeonRun runWithClearRoom(DungeonDefinition d, PlayerMock... players) throws SQLException {
        DungeonRun run = activeRun(d, players);
        run.originY = 64;
        DungeonLayout.RoomPlan plan = new DungeonLayout.RoomPlan(0, "crypt_room", "room", 0, 20, 0, 0, 9, 5, 9, List.of());
        DungeonDefinition.RoomSettings settings = new DungeonDefinition.RoomSettings(DungeonDefinition.Objective.CLEAR,
                List.of(new DungeonDefinition.MobSpawn("crypt_ghoul", 2)), 0, 0, 0, "", "");
        DungeonRun.RoomState room = new DungeonRun.RoomState(plan, settings, false);
        room.checkpoint = new Location(world, 22.5, 64, 4.5);
        room.cells.add(new Location(world, 24.5, 64, 2.5));
        room.cells.add(new Location(world, 24.5, 64, 6.5));
        DungeonLayout.RoomPlan bossPlan = new DungeonLayout.RoomPlan(1, "dungeon_boss", "boss", 0, 40, 0, 0, 17, 8, 17, List.of());
        run.rooms.getFirst().checkpoint = new Location(world, 48.5, 64, 4.5);
        run.rooms.clear();
        run.rooms.add(room);
        run.rooms.add(new DungeonRun.RoomState(bossPlan, DungeonDefinition.RoomSettings.PLAIN, true));
        run.rooms.getLast().checkpoint = new Location(world, 48.5, 64, 4.5);
        run.plan = new DungeonLayout.Plan(List.of(plan, bossPlan), List.of(new DungeonLayout.Door(0, 1, new DungeonLayout.Port(28, 1, 4, "east"),
                new DungeonLayout.Port(40, 1, 4, "west"))), List.of());
        return run;
    }

    @Test
    void aRoomWakesWhenAPlayerStandsInItAndOpensWhenItsMobsAreGone() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonRun run = runWithClearRoom(define("rooms", BASE), p);
        service.tick();
        assertFalse(run.rooms.getFirst().active, "nobody is in the room yet");
        p.setLocation(new Location(world, 24.5, 65, 4.5));
        service.tick();
        DungeonRun.RoomState room = run.rooms.getFirst();
        assertTrue(room.active);
        assertEquals(2, room.mobs.size());
        service.tick();
        assertFalse(room.cleared, "the ghouls are alive");
        for (UUID id : new ArrayList<>(room.mobs)) {
            server.getEntity(id).remove();
        }
        service.tick();
        assertTrue(room.cleared);
        service.tick();
        assertEquals(1, run.current);
    }

    @Test
    void aPlayerOutsideEveryRoomDoesNotWakeTheNextOne() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonRun run = runWithClearRoom(define("rooms", BASE), p);
        p.setLocation(new Location(world, 5, 65, 5));
        service.tick();
        assertFalse(run.rooms.getFirst().active);
        assertTrue(run.rooms.getFirst().mobs.isEmpty());
    }

    /** Replaces the clear room of {@link #runWithClearRoom} by one with another goal. */
    private DungeonRun runWithGoal(DungeonDefinition.RoomSettings settings, PlayerMock p, int cells) throws SQLException {
        DungeonRun run = runWithClearRoom(define("goal", BASE), p);
        DungeonRun.RoomState old = run.rooms.getFirst();
        DungeonRun.RoomState room = new DungeonRun.RoomState(old.plan, settings, false);
        room.checkpoint = old.checkpoint;
        for (int i = 0; i < cells; i++) {
            room.cells.add(new Location(world, 21.5 + i, 64, 2.5));
        }
        run.rooms.set(0, room);
        p.setLocation(new Location(world, 24.5, 65, 4.5));
        return run;
    }

    @Test
    void aKeyRoomOpensWhenItsKeeperIsGone() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonRun run = runWithGoal(new DungeonDefinition.RoomSettings(DungeonDefinition.Objective.KEY, List.of(new DungeonDefinition.MobSpawn("crypt_ghoul", 2)),
                0, 0, 0, "", "crypt_ghoul"), p, 4);
        service.tick();
        DungeonRun.RoomState room = run.rooms.getFirst();
        assertNotNull(room.keeper, "one of the mobs is marked as the keeper");
        assertTrue(room.mobs.contains(room.keeper));
        service.tick();
        assertFalse(room.cleared);
        server.getEntity(room.keeper).remove();
        service.tick();
        assertTrue(room.cleared);
        assertTrue(room.mobs.isEmpty(), "the other mobs are removed with the keeper");
    }

    @Test
    void aSwitchRoomOpensWhenEverySwitchWasPressed() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonRun run = runWithGoal(new DungeonDefinition.RoomSettings(DungeonDefinition.Objective.SWITCHES, List.of(), 0, 0, 3, "", ""), p, 5);
        service.tick();
        DungeonRun.RoomState room = run.rooms.getFirst();
        assertEquals(3, room.switches.size());
        List<Location> buttons = new ArrayList<>(room.switches.values());
        for (int i = 0; i < 3; i++) {
            Location l = buttons.get(i);
            assertEquals(org.bukkit.Material.POLISHED_BLACKSTONE_BUTTON, l.getBlock().getType());
            server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null,
                    l.getBlock(), org.bukkit.block.BlockFace.UP, org.bukkit.inventory.EquipmentSlot.HAND));
            service.tick();
            assertEquals(i == 2, room.cleared, "the room stays closed until the last switch");
        }
        assertEquals(3, room.pressed.size());
        assertTrue(room.cleared);
    }

    @Test
    void aSwitchPressedTwiceCountsOnceAndAnOutsiderCannotPressIt() throws SQLException {
        PlayerMock p = player("Alice");
        PlayerMock stranger = player("Mallory");
        DungeonRun run = runWithGoal(new DungeonDefinition.RoomSettings(DungeonDefinition.Objective.SWITCHES, List.of(), 0, 0, 2, "", ""), p, 3);
        service.tick();
        DungeonRun.RoomState room = run.rooms.getFirst();
        Location one = room.switches.values().iterator().next();
        var press = (java.util.function.Consumer<PlayerMock>) who -> server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerInteractEvent(who,
                org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, one.getBlock(), org.bukkit.block.BlockFace.UP, org.bukkit.inventory.EquipmentSlot.HAND));
        press.accept(stranger);
        assertEquals(0, room.pressed.size());
        press.accept(p);
        press.accept(p);
        assertEquals(1, room.pressed.size());
    }

    @Test
    void switchesResetWhenTheTimeRunsOut() throws SQLException {
        PlayerMock p = player("Alice");
        DungeonRun run = runWithGoal(new DungeonDefinition.RoomSettings(DungeonDefinition.Objective.SWITCHES, List.of(), 10, 0, 3, "", ""), p, 4);
        service.tick();
        DungeonRun.RoomState room = run.rooms.getFirst();
        Location one = room.switches.values().iterator().next();
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null,
                one.getBlock(), org.bukkit.block.BlockFace.UP, org.bukkit.inventory.EquipmentSlot.HAND));
        assertEquals(1, room.pressed.size());
        clock.addAndGet(11_000);
        service.tick();
        assertEquals(0, room.pressed.size());
        assertFalse(room.cleared);
    }
}
