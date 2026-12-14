package dev.nexus.network;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The network layer must not run unsigned when signing is required, and must say why. */
class NetworkFailClosedTest {

    private static final String STRONG = "q7Vn2xLk9Pw4Zd8Rf3Ty6Hb1Jm5Cs0Ua";

    private ServerMock server;
    private NexusCore core;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private NexusNetwork loadWithConfig(String yaml) throws Exception {
        if (yaml != null) {
            File dir = new File(core.getDataFolder().getParentFile(), core.getDataFolder().getName().replace("NexusCore", "NexusNetwork"));
            assertTrue(dir.mkdirs());
            Files.writeString(new File(dir, "config.yml").toPath(), yaml);
        }
        return MockBukkit.load(NexusNetwork.class);
    }

    private static NetworkSettings settings(String secret, Boolean authentication) {
        return new NetworkSettings("alpha", "g", List.of(), "", 25565, secret, 5, 20, 250, 2000, 120, 16384, 60, false, "maint", authentication);
    }

    // ------------------------------------------------------------------ the secret policy

    @Test
    void weakSecretsAreRefusedWithAReasonThatDoesNotRepeatThem() {
        assertTrue(SecretPolicy.problem(null).isPresent());
        assertTrue(SecretPolicy.problem("   ").isPresent());
        assertTrue(SecretPolicy.problem("short-secret").orElseThrow().contains("12 characters"));
        assertTrue(SecretPolicy.problem("changemechangemechangemechangeme").isPresent(), "a placeholder repeated is still a placeholder");
        assertTrue(SecretPolicy.problem("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").orElseThrow().contains("different characters"));
        assertTrue(SecretPolicy.problem(" " + STRONG).orElseThrow().contains("space"));
        for (String bad : new String[]{"short-secret", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}) {
            assertFalse(SecretPolicy.problem(bad).orElseThrow().contains(bad), "the secret is never echoed");
        }
        assertTrue(SecretPolicy.problem(STRONG).isEmpty());
        assertTrue(SecretPolicy.problem(SecretPolicy.generate()).isEmpty(), "generated secrets pass");
    }

    @Test
    void aSharedDatabaseAlwaysRequiresAuthentication() {
        assertTrue(settings("", false).authenticationRequired(true), "false in the config does not switch it off for several servers");
        assertTrue(settings("", null).authenticationRequired(true));
        assertFalse(settings("", false).authenticationRequired(false), "one server on SQLite may opt out");
        assertTrue(settings("", true).authenticationRequired(false));
        assertTrue(settings("", true).secretProblem(false).isPresent());
        assertTrue(settings("", false).secretProblem(true).isPresent());
        assertTrue(settings("", false).secretProblem(false).isEmpty());
        assertTrue(settings(STRONG, true).secretProblem(true).isEmpty());
    }

    // ------------------------------------------------------------------ the service

    @Test
    void aServiceCannotBeBuiltWithoutAUsableSecretWhenSigningIsRequired() throws Exception {
        NetworkStore store = new NetworkStore(core.database());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new NetworkService(MockBukkit.createMockPlugin(), store, settings("", true), System::currentTimeMillis));
        assertTrue(e.getMessage().contains("no secret is set"), e.getMessage());
        assertThrows(IllegalStateException.class,
                () -> new NetworkService(MockBukkit.createMockPlugin(), store, settings("too-short", true), System::currentTimeMillis));
        assertDoesNotThrow(() -> new NetworkService(MockBukkit.createMockPlugin(), store, settings(STRONG, true), System::currentTimeMillis));
    }

    @Test
    void aReloadWithAWeakSecretKeepsTheOldSettings() throws Exception {
        NetworkStore store = new NetworkStore(core.database());
        NetworkService service = new NetworkService(MockBukkit.createMockPlugin(), store, settings(STRONG, true), System::currentTimeMillis);
        assertTrue(service.signed());
        assertThrows(IllegalStateException.class, () -> service.update(settings("weak", true)));
        assertTrue(service.signed(), "still signing with the old secret");
        assertEquals(STRONG, service.settings().secret());
    }

    // ------------------------------------------------------------------ the plugin

    @Test
    void theDefaultConfigDoesNotStartWithoutASecret() throws Exception {
        NexusNetwork plugin = loadWithConfig(null);
        assertFalse(plugin.isEnabled(), "authentication is on by default and there is no secret");
        assertNull(server.getServicesManager().load(NetworkService.class), "no network service is offered to other plugins");
    }

    @Test
    void aWeakConfiguredSecretDoesNotStartThePlugin() throws Exception {
        NexusNetwork plugin = loadWithConfig("security:\n  secret: \"hunter2\"\n");
        assertFalse(plugin.isEnabled());
        assertNull(server.getServicesManager().load(NetworkService.class));
    }

    @Test
    void aStrongSecretStartsAndSignsMessages() throws Exception {
        NexusNetwork plugin = loadWithConfig("security:\n  secret: \"" + STRONG + "\"\n");
        assertTrue(plugin.isEnabled());
        assertTrue(plugin.network().signed());
    }

    @Test
    void aSingleServerCanOptOutExplicitly() throws Exception {
        NexusNetwork plugin = loadWithConfig("security:\n  authentication: false\n");
        assertTrue(plugin.isEnabled(), "SQLite, one server, signing explicitly off");
        assertFalse(plugin.network().signed());
    }
}
