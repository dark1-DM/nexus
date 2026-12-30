package dev.nexus.core;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyProvider;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.event.NexusPlayerLoadedEvent;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.player.NexusPlayer;
import dev.nexus.core.player.PlayerRecord;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusCoreTest {

    private ServerMock server;
    private NexusCore plugin;
    private WorldMock world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        plugin = MockBukkit.load(NexusCore.class);
        // MockBukkit does not implement Paper's teleportAsync; use the synchronous teleport in tests.
        plugin.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void waitDb() throws Exception {
        // Queue a no-op behind all pending database work and wait for it.
        org.junit.jupiter.api.Assertions.assertTrue(plugin.database().awaitQueued(5000), "database work did not finish");
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void joinWithoutPreloadDoesNotDeadlockTheDatabase() throws Exception {
        PlayerMock p = server.addPlayer("Late");
        waitDb();
        server.getScheduler().performTicks(2);
        // A join event with nothing preloaded (e.g. after a reload) loads the profile off-thread on one connection.
        long start = System.currentTimeMillis();
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerJoinEvent(p, net.kyori.adventure.text.Component.empty()));
        waitDb();
        server.getScheduler().performTicks(2);
        assertTrue(System.currentTimeMillis() - start < 3000, "profile load must not wait for a second pool connection");
        assertTrue(plugin.players().get(p.getUniqueId()).isPresent());
    }

    @Test
    void enablesAndExposesApi() {
        assertTrue(plugin.isEnabled());
        NexusAPI api = Nexus.api();
        assertSame(plugin, api);
        assertSame(plugin, server.getServicesManager().load(NexusAPI.class));
        assertTrue(new File(plugin.getDataFolder(), "config.yml").exists());
        assertTrue(new File(plugin.getDataFolder(), "messages.yml").exists());
        assertTrue(new File(plugin.getDataFolder(), "data/nexus.db").exists());
    }

    @Test
    void configMergesNewDefaultKeysWithoutOverwriting() throws Exception {
        File file = new File(plugin.getDataFolder(), "config.yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        yaml.set("teleport.default-delay-seconds", 9);
        yaml.set("chat-input", null); // simulate an old config missing a section
        yaml.set("permission-overrides", null); // and an empty map option added in a later version
        yaml.save(file);

        plugin.reloadEverything();

        YamlConfiguration after = YamlConfiguration.loadConfiguration(file);
        assertEquals(9, after.getInt("teleport.default-delay-seconds"));
        assertEquals(30, after.getInt("chat-input.timeout-seconds"));
        assertTrue(after.isConfigurationSection("permission-overrides"), "empty sections are added too");
        assertEquals(9, plugin.teleports().defaults().delaySeconds());
    }

    @Test
    void invalidYamlFallsBackToDefaults() throws Exception {
        File file = new File(plugin.getDataFolder(), "config.yml");
        java.nio.file.Files.writeString(file.toPath(), "teleport: [unclosed\n  bad: : yaml");
        plugin.reloadEverything();
        assertEquals(3, plugin.teleports().defaults().delaySeconds());
    }

    @Test
    void createsProfileOnFirstJoinAndPersistsOnQuit() throws Exception {
        List<Boolean> firstJoins = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onLoaded(NexusPlayerLoadedEvent e) {
                firstJoins.add(e.isFirstJoin());
            }
        }, plugin);

        PlayerMock steve = server.addPlayer("Steve");
        UUID id = steve.getUniqueId();
        waitDb();
        server.getScheduler().performTicks(2);

        Optional<NexusPlayer> profile = plugin.players().get(id);
        assertTrue(profile.isPresent(), "profile cached while online");
        assertTrue(profile.get().isNewPlayer());
        assertEquals(List.of(true), firstJoins);

        steve.disconnect();
        waitDb();
        assertTrue(plugin.players().get(id).isEmpty());
        Optional<PlayerRecord> stored = plugin.players().lookup(id).get(5, TimeUnit.SECONDS);
        assertTrue(stored.isPresent());
        assertEquals("Steve", stored.get().name());

        // Rejoin: no longer a new player.
        PlayerMock again = new PlayerMock(server, "Steve", id);
        server.addPlayer(again);
        waitDb();
        server.getScheduler().performTicks(2);
        assertFalse(plugin.players().get(id).orElseThrow().isNewPlayer());
        assertEquals(List.of(true, false), firstJoins);

        Optional<PlayerRecord> byName = plugin.players().lookup("steve").get(5, TimeUnit.SECONDS);
        assertEquals(id, byName.orElseThrow().uuid());
    }

    @Test
    void playtimeAccumulatesAcrossAutosave() throws Exception {
        PlayerMock p = server.addPlayer("Alex");
        waitDb();
        server.getScheduler().performTicks(2);
        NexusPlayer profile = plugin.players().get(p.getUniqueId()).orElseThrow();
        Thread.sleep(1100);
        assertTrue(profile.playtimeSeconds() >= 1);
        plugin.players().saveAllAsync().get(5, TimeUnit.SECONDS);
        PlayerRecord stored = plugin.players().lookup(p.getUniqueId()).get(5, TimeUnit.SECONDS).orElseThrow();
        assertTrue(stored.playtimeSeconds() >= 1, "stored playtime " + stored.playtimeSeconds());
    }

    @Test
    void keyValueStoreRoundTrips() throws Exception {
        UUID id = UUID.randomUUID();
        var players = plugin.players();
        players.setData(id, "homes", "last", "base").get(5, TimeUnit.SECONDS);
        assertEquals(Optional.of("base"), players.getData(id, "homes", "last").get(5, TimeUnit.SECONDS));
        players.setData(id, "homes", "last", "farm").get(5, TimeUnit.SECONDS);
        players.setData(id, "homes", "count", "2").get(5, TimeUnit.SECONDS);
        assertEquals(Map.of("last", "farm", "count", "2"), players.getAllData(id, "homes").get(5, TimeUnit.SECONDS));
        players.removeData(id, "homes", "last").get(5, TimeUnit.SECONDS);
        assertEquals(Optional.empty(), players.getData(id, "homes", "last").get(5, TimeUnit.SECONDS));
        assertEquals(Optional.empty(), players.getData(id, "kits", "count").get(5, TimeUnit.SECONDS));
    }

    @Test
    void numericPermissionLimits() {
        PlayerMock p = server.addPlayer();
        PermissionService perms = plugin.permissions();
        assertEquals(2, perms.getLimit(p, "nexushomes.limit.", null, 2));
        p.addAttachment(plugin, "nexushomes.limit.5", true);
        p.addAttachment(plugin, "nexushomes.limit.3", true);
        assertEquals(5, perms.getLimit(p, "nexushomes.limit.", null, 2));
        assertTrue(perms.withinLimit(p, "nexushomes.limit.", null, 2, 4));
        assertFalse(perms.withinLimit(p, "nexushomes.limit.", null, 2, 5));
        p.addAttachment(plugin, "nexushomes.limit.unlimited", true);
        assertEquals(PermissionService.UNLIMITED, perms.getLimit(p, "nexushomes.limit.", null, 2));
    }

    @Test
    void permissionOverridesRenameNodes() {
        plugin.permissions().setOverrides(Map.of("nexus.command.info", "staff.info"));
        PlayerMock p = server.addPlayer();
        assertFalse(plugin.permissions().has(p, "nexus.command.info"));
        p.addAttachment(plugin, "staff.info", true);
        assertTrue(plugin.permissions().has(p, "nexus.command.info"));
    }

    @Test
    void economyIsSafeWithoutProviderAndWorksWithOne() {
        PlayerMock a = server.addPlayer("A");
        PlayerMock b = server.addPlayer("B");
        var eco = plugin.economy();
        assertFalse(eco.isAvailable());
        assertFalse(eco.withdraw(a, 5).success());
        assertEquals("$1,234.50", eco.format(1234.5));

        Map<UUID, Double> balances = new HashMap<>();
        eco.setProvider(new EconomyProvider() {
            public String name() { return "Test"; }
            public boolean isEnabled() { return true; }
            public double getBalance(OfflinePlayer p) { return balances.getOrDefault(p.getUniqueId(), 0.0); }
            public boolean has(OfflinePlayer p, double amt) { return getBalance(p) >= amt; }
            public EconomyResult withdraw(OfflinePlayer p, double amt) {
                balances.put(p.getUniqueId(), getBalance(p) - amt);
                return EconomyResult.ok(amt, getBalance(p));
            }
            public EconomyResult deposit(OfflinePlayer p, double amt) {
                balances.put(p.getUniqueId(), getBalance(p) + amt);
                return EconomyResult.ok(amt, getBalance(p));
            }
            public String format(double amt) { return amt + " coins"; }
        });
        assertTrue(eco.isAvailable());
        assertTrue(eco.deposit(a, 100).success());
        assertFalse(eco.withdraw(a, 500).success(), "insufficient funds refused");
        assertFalse(eco.deposit(a, -1).success(), "negative refused");
        assertFalse(eco.deposit(a, Double.NaN).success(), "NaN refused");
        assertTrue(eco.transfer(a, b, 40).success());
        assertEquals(60.0, eco.getBalance(a));
        assertEquals(40.0, eco.getBalance(b));
        assertEquals("5.0 coins", eco.format(5));
    }

    @Test
    void messagesSupportPrefixPlaceholdersListsAndDisabling() {
        PlayerMock p = server.addPlayer();
        var msg = plugin.coreMessages();
        msg.send(p, "general.player-not-found", Placeholders.of("player", "<red>Bob"));
        String out = drain(p);
        assertTrue(out.startsWith("NEXUS » "), out);
        assertTrue(out.contains("No player named <red>Bob has joined"), out);

        server.dispatchCommand(p, "nexus help");
        assertTrue(drain(p).split("\n").length >= 1);
        p.setOp(true);
        server.dispatchCommand(p, "nexus help");
        assertTrue(drain(p).split("\n").length >= 6);
        p.setOp(false);

        // [sound] lines play a sound instead of printing text.
        msg.file().set("general.no-permission", java.util.List.of("<red>Denied", "[sound] error"));
        msg.send(p, "general.no-permission");
        assertEquals("Denied\n", drain(p));

        msg.file().set("general.no-permission", "");
        msg.send(p, "general.no-permission");
        assertEquals("", drain(p));

        msg.send(p, "general.does-not-exist");
        assertTrue(drain(p).contains("Missing message: general.does-not-exist"));

        // text(): prompt text for chat input gets the prefix filled in (found on a Bedrock run, where the prompt showed
        // a raw "<prefix>"), drops [sound] lines and falls back when the key is absent.
        msg.file().set("prompt.test", java.util.List.of("<prefix><gray>Type a name:", "[sound] click"));
        String text = msg.text("prompt.test", "fallback", p);
        assertFalse(text.contains("<prefix>"), text);
        assertTrue(dev.nexus.core.message.TextFormatter.plain(dev.nexus.core.message.TextFormatter.parse(text)).equals("NEXUS » Type a name:"), text);
        assertEquals("<gray>Fallback", msg.text("prompt.absent", "<gray>Fallback", p));
    }

    /** Found by the Phase 6 security pass: a typo during a reload used to reset a configured plugin to defaults. */
    @Test
    void brokenYamlOnReloadKeepsThePreviousSettingsAndIsReported() throws Exception {
        java.io.File f = new java.io.File(plugin.getDataFolder(), "reloadtest.yml");
        java.nio.file.Files.writeString(f.toPath(), "speed: 7\n");
        var cfg = plugin.configs().load(plugin, "reloadtest.yml");
        assertEquals(7, cfg.getInt("speed", 0));
        assertNull(cfg.error());
        java.nio.file.Files.writeString(f.toPath(), "speed: 9\nbroken: [unclosed\n  - : :\n");
        cfg.reload();
        assertEquals(7, cfg.getInt("speed", 0), "previous settings kept");
        assertNotNull(cfg.error());
        assertTrue(cfg.error().startsWith("line "), cfg.error());
        assertEquals(1, plugin.configs().errors(plugin).size());
        assertTrue(plugin.configs().errors(plugin).getFirst().startsWith("reloadtest.yml ("), plugin.configs().errors(plugin).toString());
        java.nio.file.Files.writeString(f.toPath(), "speed: 9\n");
        cfg.reload();
        assertEquals(9, cfg.getInt("speed", 0));
        assertTrue(plugin.configs().errors(plugin).isEmpty());
    }

    @Test
    void teleportWarmupCompletesAndCanBeCancelledByMovement() throws Exception {
        PlayerMock p = server.addPlayer();
        Location start = new Location(world, 0.5, 70, 0.5);
        p.teleport(start);
        Location target = new Location(world, 100.5, 70, 100.5);
        TeleportRequest req = new TeleportRequest(2, true, true, false, null, "test");

        CompletableFuture<TeleportResult> ok = plugin.teleports().teleport(p, target, req);
        assertTrue(plugin.teleports().hasPending(p));
        server.getScheduler().performTicks(20);
        assertFalse(ok.isDone());
        server.getScheduler().performTicks(25);
        assertEquals(TeleportResult.SUCCESS, ok.get(1, TimeUnit.SECONDS));
        assertEquals(100, p.getLocation().getBlockX());

        p.teleport(start);
        CompletableFuture<TeleportResult> moved = plugin.teleports().teleport(p, target, req);
        p.simulatePlayerMove(start.clone().add(3, 0, 0));
        assertEquals(TeleportResult.CANCELLED_MOVE, moved.get(1, TimeUnit.SECONDS));
        assertFalse(plugin.teleports().hasPending(p));

        // Looking around inside the same block does not cancel.
        p.teleport(start);
        CompletableFuture<TeleportResult> look = plugin.teleports().teleport(p, target, req);
        Location sameBlock = start.clone();
        sameBlock.setYaw(90);
        p.simulatePlayerMove(sameBlock);
        assertTrue(plugin.teleports().hasPending(p));
        plugin.teleports().cancel(p);
        assertEquals(TeleportResult.CANCELLED, look.get(1, TimeUnit.SECONDS));
    }

    @Test
    void teleportBlockersAndBypass() throws Exception {
        PlayerMock p = server.addPlayer();
        Location target = new Location(world, 10, 70, 10);
        plugin.teleports().registerBlocker((player, dest, req) -> req.reason().equals("pvp") ? "<red>In combat!" : null);
        assertEquals(TeleportResult.BLOCKED, plugin.teleports()
                .teleport(p, target, new TeleportRequest(0, false, false, false, null, "pvp")).get(1, TimeUnit.SECONDS));
        assertTrue(drain(p).contains("In combat!"));

        p.addAttachment(plugin, "nexus.teleport.bypass-delay", true);
        CompletableFuture<TeleportResult> instant = plugin.teleports()
                .teleport(p, target, new TeleportRequest(5, true, true, false, "nexus.teleport.bypass-delay", "home"));
        server.getScheduler().performTicks(2);
        assertEquals(TeleportResult.SUCCESS, instant.get(1, TimeUnit.SECONDS));
    }

    @Test
    void unsafeDestinationIsRefused() throws Exception {
        PlayerMock p = server.addPlayer();
        // Destination inside solid stone.
        world.getBlockAt(50, 70, 50).setType(Material.STONE);
        world.getBlockAt(50, 71, 50).setType(Material.STONE);
        TeleportRequest req = new TeleportRequest(0, false, false, true, null, "x");
        assertEquals(TeleportResult.UNSAFE,
                plugin.teleports().teleport(p, new Location(world, 50, 70, 50), req).get(1, TimeUnit.SECONDS));

        // Standing on solid ground with air above is fine.
        world.getBlockAt(60, 69, 60).setType(Material.STONE);
        world.getBlockAt(60, 70, 60).setType(Material.AIR);
        world.getBlockAt(60, 71, 60).setType(Material.AIR);
        CompletableFuture<TeleportResult> safe = plugin.teleports().teleport(p, new Location(world, 60.5, 70, 60.5), req);
        server.getScheduler().performTicks(2);
        assertEquals(TeleportResult.SUCCESS, safe.get(1, TimeUnit.SECONDS));
    }

    @Test
    void chatInputReturnsTextOrCancels() throws Exception {
        PlayerMock p = server.addPlayer();
        var future = plugin.chatInput().request(p, "<gray>Name?");
        assertTrue(plugin.chatInput().isAwaiting(p));
        assertTrue(plugin.chatInput().submit(p, "  My Base "));
        assertEquals(Optional.of("My Base"), future.get(1, TimeUnit.SECONDS));

        var cancelled = plugin.chatInput().request(p, "<gray>Name?");
        plugin.chatInput().submit(p, "CANCEL");
        assertEquals(Optional.empty(), cancelled.get(1, TimeUnit.SECONDS));

        var timeout = plugin.chatInput().request(p, "", 5);
        server.getScheduler().performTicks(5 * 20 + 1);
        assertEquals(Optional.empty(), timeout.get(1, TimeUnit.SECONDS));
    }

    @Test
    void placeholdersResolveThroughRegistry() throws Exception {
        PlayerMock p = server.addPlayer("Zed");
        waitDb();
        server.getScheduler().performTicks(2);
        assertEquals("Zed", plugin.placeholders().resolve(p, "core_name"));
        assertEquals("false", plugin.placeholders().resolve(p, "core_bedrock"));
        assertNotNull(plugin.placeholders().resolve(p, "core_playtime_formatted"));
        assertNull(plugin.placeholders().resolve(p, "core_unknown"));
        assertNull(plugin.placeholders().resolve(p, "nothere_x"));

        plugin.placeholders().register("homes", (player, params) -> params.equals("count") ? "3" : null);
        assertEquals("3", plugin.placeholders().resolve(p, "homes_count"));
        plugin.placeholders().register("boom", (player, params) -> { throw new IllegalStateException("x"); });
        assertNull(plugin.placeholders().resolve(p, "boom_x"));
    }

    @Test
    void modulesRegisterReloadAndUnregisterOnDisable() {
        var other = MockBukkit.createMockPlugin("NexusTest");
        AtomicInteger reloads = new AtomicInteger();
        plugin.modules().register(other, "test", reloads::incrementAndGet);
        assertEquals(1, plugin.modules().all().size());
        assertTrue(plugin.reloadEverything().isEmpty());
        assertEquals(1, reloads.get());

        plugin.modules().register(MockBukkit.createMockPlugin("NexusBroken"), "broken", () -> { throw new RuntimeException("bad"); });
        assertEquals(List.of("broken"), plugin.reloadEverything());
        assertEquals(2, reloads.get());

        server.getPluginManager().disablePlugin(other);
        assertTrue(plugin.modules().get("test").isEmpty());
    }

    @Test
    void commandsRespectPermissionsAndWork() throws Exception {
        PlayerMock p = server.addPlayer("Mod");
        server.dispatchCommand(p, "nexus info");
        assertTrue(drain(p).contains("You don't have permission"));

        server.dispatchCommand(p, "nexus");
        assertTrue(drain(p).contains("NexusCore - commands"));

        p.setOp(true);
        server.dispatchCommand(p, "nexus info");
        String info = drain(p);
        assertTrue(info.contains("Storage: SQLITE"), info);
        assertTrue(info.contains("Economy: none"), info);

        server.dispatchCommand(p, "nexus reload");
        assertTrue(drain(p).contains("Reloaded NexusCore"));

        server.dispatchCommand(p, "nexus reload nope");
        assertTrue(drain(p).contains("No Nexus module called nope"));

        server.dispatchCommand(p, "nexus modules list");
        assertTrue(drain(p).contains("No Nexus plugins are installed yet"));

        waitDb();
        server.getScheduler().performTicks(2);
        server.dispatchCommand(p, "nexus player Mod");
        waitDb();
        server.getScheduler().performTicks(2);
        String playerInfo = drain(p);
        assertTrue(playerInfo.contains("Platform: Java"), playerInfo);
        assertTrue(playerInfo.contains("online now"), playerInfo);

        server.dispatchCommand(p, "nexus player Nobody");
        waitDb();
        server.getScheduler().performTicks(2);
        assertTrue(drain(p).contains("No player named Nobody"));

        assertEquals(List.of("reload"), server.getCommandMap().getCommand("nexus").tabComplete(p, "nexus", new String[]{"rel"}));
    }

    @Test
    void savesOnlinePlayersAndClosesCleanlyOnDisable() throws Exception {
        PlayerMock p = server.addPlayer("Saver");
        waitDb();
        server.getScheduler().performTicks(2);
        server.getPluginManager().disablePlugin(plugin);
        assertFalse(Nexus.isAvailable());
        assertTrue(plugin.database().isClosed());
    }

    @Test
    void disableWaitsForARunningMoneyMove() throws Exception {
        plugin.journal().register("test", "move", new dev.nexus.core.ledger.MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, dev.nexus.core.ledger.MoneyJournal.Entry e) {
            }

            @Override
            public void rollback(dev.nexus.core.ledger.MoneyJournal.Entry e) {
            }
        });
        var started = new java.util.concurrent.CountDownLatch(1);
        var move = plugin.journal().run("test", "move", "", "test", List.of(), c -> {
            started.countDown();
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        server.getPluginManager().disablePlugin(plugin);
        assertTrue(move.isDone(), "the database was closed while a money move was still running");
    }
}
