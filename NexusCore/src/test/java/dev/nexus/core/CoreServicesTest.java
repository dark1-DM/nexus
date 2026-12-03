package dev.nexus.core;

import dev.nexus.core.audit.AuditEntry;
import dev.nexus.core.integration.IntegrationInfo;
import dev.nexus.core.integration.IntegrationService;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.util.NexusLogger;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.io.File;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1 Core additions: transactions, languages, persistent cooldowns, masking, integrations, progress, audit. */
class CoreServicesTest {

    private ServerMock server;
    private NexusCore core;
    private WorldMock world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void waitDb() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    // ---- database transactions ----

    @Test
    void transactionsCommitTogetherOrNotAtAll() throws Exception {
        var db = core.database();
        String t = db.table("tx_test");
        db.update("CREATE TABLE " + t + " (id INT PRIMARY KEY, v INT NOT NULL)");
        db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + t + " (id, v) VALUES (?, ?)")) {
                ps.setInt(1, 1);
                ps.setInt(2, 10);
                ps.executeUpdate();
                ps.setInt(1, 2);
                ps.setInt(2, 20);
                ps.executeUpdate();
            }
            return null;
        });
        assertEquals(2, db.select("SELECT id FROM " + t, rs -> rs.getInt(1)).size());

        // The second insert violates the primary key: the first one must be rolled back with it.
        assertThrows(SQLException.class, () -> db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + t + " (id, v) VALUES (?, ?)")) {
                ps.setInt(1, 3);
                ps.setInt(2, 30);
                ps.executeUpdate();
                ps.setInt(1, 1);
                ps.setInt(2, 99);
                ps.executeUpdate();
            }
            return null;
        }));
        assertEquals(2, db.select("SELECT id FROM " + t, rs -> rs.getInt(1)).size(), "row 3 rolled back");

        // A runtime failure (e.g. "listing already sold") rolls back too, and async works the same way.
        var failed = db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + t + " SET v = 0")) {
                ps.executeUpdate();
            }
            throw new IllegalStateException("abort");
        });
        assertThrows(Exception.class, () -> failed.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(10, 20), db.select("SELECT v FROM " + t + " ORDER BY id", rs -> rs.getInt(1)));
    }

    // ---- languages ----

    @Test
    void translationsOverrideKeysPerServerAndPerPlayer() throws Exception {
        File lang = new File(core.getDataFolder(), "lang");
        assertTrue(lang.mkdirs() || lang.isDirectory());
        YamlConfiguration de = new YamlConfiguration();
        de.set("general.player-only", "Nur für Spieler.");
        de.save(new File(lang, "messages_de.yml"));
        YamlConfiguration fr = new YamlConfiguration();
        fr.set("general.player-only", "Réservé aux joueurs.");
        fr.save(new File(lang, "messages_fr_ca.yml"));

        core.coreConfig().set("language", "de");
        core.coreConfig().save();
        core.reloadEverything();
        PlayerMock p = server.addPlayer();
        drain(p);
        core.coreMessages().send(p, "general.player-only");
        assertEquals("Nur für Spieler.\n", drain(p));
        core.coreMessages().send(p, "general.no-permission");
        assertFalse(drain(p).isBlank(), "keys missing from the translation fall back to messages.yml");

        core.coreConfig().set("per-player-language", true);
        core.coreConfig().save();
        core.reloadEverything();
        p.setLocale(Locale.CANADA_FRENCH);
        core.coreMessages().send(p, "general.player-only");
        assertEquals("Réservé aux joueurs.\n", drain(p));
        p.setLocale(Locale.JAPAN);
        core.coreMessages().send(p, "general.player-only");
        assertEquals("Nur für Spieler.\n", drain(p), "no Japanese file: server language");
    }

    // ---- cooldowns ----

    @Test
    void persistentCooldownsSurviveARestartOfMemory() throws Exception {
        UUID id = UUID.randomUUID();
        core.cooldowns().setPersistent(id, "kits:weekly", 60_000).get(5, TimeUnit.SECONDS);
        core.cooldowns().set(id, "homes:teleport", 60_000);
        core.cooldowns().clearAll(id); // what a restart does to memory
        assertFalse(core.cooldowns().isActive(id, "kits:weekly"));

        core.cooldowns().loadBlocking(id);
        assertTrue(core.cooldowns().isActive(id, "kits:weekly"));
        assertTrue(core.cooldowns().remaining(id, "kits:weekly") > 50_000);
        assertFalse(core.cooldowns().isActive(id, "homes:teleport"), "memory-only cooldowns end on restart");

        core.cooldowns().clearPersistent(id, "kits:weekly").get(5, TimeUnit.SECONDS);
        core.cooldowns().clearAll(id);
        core.cooldowns().loadBlocking(id);
        assertFalse(core.cooldowns().isActive(id, "kits:weekly"));
    }

    // ---- logging ----

    @Test
    void secretsAreMaskedInLogs() {
        assertEquals("jdbc:mysql://root:****@db:3306/nexus", NexusLogger.mask("jdbc:mysql://root:hunter2@db:3306/nexus"));
        assertEquals("password=**** user=bob", NexusLogger.mask("password=hunter2 user=bob"));
        assertEquals("bot-token: ****", NexusLogger.mask("bot-token: abc.def"));
        assertEquals("api_key=****", NexusLogger.mask("api_key=\"s3cr3t value\""));
        assertEquals("https://discord.com/api/webhooks/123456/****",
                NexusLogger.mask("https://discord.com/api/webhooks/123456/AbC-def_GhI"));
        String token = "MTA" + "x".repeat(21) + ".GaBcDe." + "y".repeat(30);
        assertEquals("token ****", NexusLogger.mask("token " + token));
        assertEquals("nothing secret here", NexusLogger.mask("nothing secret here"));
    }

    @Test
    void moduleDebugCanBeSwitchedOnPerPlugin() {
        var other = MockBukkit.createMockPlugin("NexusDemo");
        NexusLogger log = core.logger(other);
        assertFalse(log.isDebug());
        server.dispatchCommand(server.getConsoleSender(), "nexus debug NexusDemo on");
        assertTrue(log.isDebug());
        assertFalse(core.nexusLogger().isDebug(), "global debug untouched");
        server.dispatchCommand(server.getConsoleSender(), "nexus debug NexusDemo off");
        assertFalse(log.isDebug());
        server.dispatchCommand(server.getConsoleSender(), "nexus debug on");
        assertTrue(log.isDebug(), "global debug includes every module");
    }

    // ---- integrations and versions ----

    @Test
    void versionsCompareNumerically() {
        assertTrue(IntegrationService.compareVersions("5.4.102", "5.4") > 0);
        assertTrue(IntegrationService.compareVersions("2.11.6", "2.12") < 0);
        assertEquals(0, IntegrationService.compareVersions("7.0", "7.0.0"));
        assertTrue(IntegrationService.compareVersions("1.7.3-b131", "1.7") > 0);
        assertTrue(IntegrationService.compareVersions("2.2.5-SNAPSHOT (b123)", "2.2") > 0);
        assertTrue(IntegrationService.compareVersions("", "1.0") < 0);
        assertTrue(core.versions().require(core, 2));
        assertFalse(core.versions().require(core, 99));
    }

    @Test
    void integrationsAreDetectedWithVersionsAndConfig() {
        MockBukkit.createMockPlugin("WorldGuard", "7.0.12");
        MockBukkit.createMockPlugin("Citizens", "2.0.35");
        MockBukkit.createMockPlugin("LuckPerms", "5.3.0");
        MockBukkit.createMockPlugin("VaultUnlocked", "2.10.0");
        core.integrations().detect();

        assertTrue(core.integrations().isActive("WorldGuard"));
        assertTrue(core.integrations().isActive(IntegrationService.VAULT), "VaultUnlocked counts as Vault");
        IntegrationInfo lp = core.integrations().info(IntegrationService.LUCKPERMS).orElseThrow();
        assertEquals(IntegrationInfo.State.OUTDATED, lp.state(), "LuckPerms 5.3 is older than 5.4");
        assertFalse(core.integrations().isActive(IntegrationService.LUCKPERMS));
        assertEquals(IntegrationInfo.State.MISSING, core.integrations().info("BlueMap").orElseThrow().state());
        assertEquals(31, core.integrations().details().size());

        var file = core.configs().load(core, "integrations.yml");
        file.set("integrations.Citizens", false);
        file.set("integrations.LuckPerms", null);
        file.set("integrations.LuckPerms.mode", "auto");
        file.set("integrations.LuckPerms.min-version", "5.0");
        file.save();
        core.reloadEverything();
        assertEquals(IntegrationInfo.State.DISABLED, core.integrations().info("Citizens").orElseThrow().state());
        assertTrue(core.integrations().isActive(IntegrationService.LUCKPERMS), "min-version override");

        PlayerMock op = server.addPlayer();
        op.setOp(true);
        drain(op);
        server.dispatchCommand(op, "nexus integrations");
        String out = drain(op);
        assertTrue(out.contains("WorldGuard 7.0.12"), out);
        assertTrue(out.contains("switched off"), out);
        assertTrue(out.contains("Not installed:"), out);
    }

    // ---- progress events ----

    static final class Recorder implements Listener {
        final List<NexusProgressEvent> events = new ArrayList<>();

        @EventHandler
        public void on(NexusProgressEvent e) {
            events.add(e);
        }
    }

    static final class Protector implements Listener {
        @EventHandler(priority = EventPriority.HIGH)
        public void on(BlockBreakEvent e) {
            if (e.getBlock().getType() == Material.BEDROCK) {
                e.setCancelled(true);
            }
        }
    }

    @Test
    void progressEventsCountOnceAndKnowPlacedBlocks() {
        Recorder rec = new Recorder();
        server.getPluginManager().registerEvents(rec, core);
        server.getPluginManager().registerEvents(new Protector(), core);
        PlayerMock p = server.addPlayer();

        Block natural = world.getBlockAt(5, 64, 5);
        natural.setType(Material.DIAMOND_ORE);
        p.simulateBlockBreak(natural);
        assertEquals(1, rec.events.size());
        NexusProgressEvent e = rec.events.getFirst();
        assertEquals(ProgressType.BLOCK_BREAK, e.type());
        assertEquals("DIAMOND_ORE", e.key());
        assertFalse(e.playerPlaced());

        rec.events.clear();
        Location loc = new Location(world, 6, 64, 6);
        p.simulateBlockPlace(Material.STONE, loc);
        assertEquals(ProgressType.BLOCK_PLACE, rec.events.getFirst().type());
        assertTrue(core.placedBlocks().isPlaced(loc.getBlock()));
        rec.events.clear();
        p.simulateBlockBreak(loc.getBlock());
        assertTrue(rec.events.getFirst().playerPlaced(), "placed by a player");
        assertFalse(core.placedBlocks().isPlaced(loc.getBlock()), "forgotten once broken");

        rec.events.clear();
        Block guarded = world.getBlockAt(7, 64, 7);
        guarded.setType(Material.BEDROCK);
        p.simulateBlockBreak(guarded);
        assertTrue(rec.events.isEmpty(), "cancelled actions never count");

        Zombie zombie = (Zombie) world.spawnEntity(new Location(world, 0, 64, 0), org.bukkit.entity.EntityType.ZOMBIE);
        zombie.setKiller(p);
        zombie.damage(100, p);
        assertTrue(rec.events.stream().anyMatch(ev -> ev.type() == ProgressType.MOB_KILL && ev.key().equals("ZOMBIE")),
                "mob kill counted");

        core.coreConfig().set("progress.disabled-types", List.of("BLOCK_BREAK"));
        core.coreConfig().save();
        core.reloadEverything();
        rec.events.clear();
        Block other = world.getBlockAt(8, 64, 8);
        other.setType(Material.STONE);
        p.simulateBlockBreak(other);
        assertTrue(rec.events.stream().noneMatch(ev -> ev.type() == ProgressType.BLOCK_BREAK));
    }

    // ---- audit log ----

    @Test
    void adminActionsAreLoggedAndReadable() throws Exception {
        PlayerMock admin = server.addPlayer("Admin");
        core.audit().record(admin, core, "balance.set", "Steve", "1000 -> 50").get(5, TimeUnit.SECONDS);
        core.audit().record(server.getConsoleSender(), core, "warp.delete", "spawn", "password=hunter2").get(5, TimeUnit.SECONDS);
        List<AuditEntry> all = core.audit().recent(10, null).get(5, TimeUnit.SECONDS);
        assertEquals(2, all.size());
        assertEquals("warp.delete", all.getFirst().action(), "newest first");
        assertNull(all.getFirst().actor());
        assertEquals("password=****", all.getFirst().details(), "secrets masked before storing");
        assertEquals(admin.getUniqueId(), all.get(1).actor());
        assertEquals(1, core.audit().recent(10, "Steve").get(5, TimeUnit.SECONDS).size());

        admin.setOp(true);
        drain(admin);
        server.dispatchCommand(admin, "nexus log");
        waitDb();
        server.getScheduler().performTicks(2);
        String out = drain(admin);
        assertTrue(out.contains("Admin log"), out);
        assertTrue(out.contains("balance.set"), out);
    }
}
