package dev.nexus.pluginmanager;

import dev.nexus.core.NexusCore;
import dev.nexus.pluginmanager.integration.ConflictDetector;
import dev.nexus.pluginmanager.integration.Finding;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.SupportLevel;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConflictDetectorTest {

    private ServerMock server;
    private NexusPluginManager manager;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        manager = MockBukkit.load(NexusPluginManager.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** A command that belongs to a plugin, like a plugin.yml command. */
    private static final class OwnedCommand extends Command implements PluginIdentifiableCommand {
        private final Plugin owner;

        OwnedCommand(String name, List<String> aliases, Plugin owner) {
            super(name, "", "/" + name, aliases);
            this.owner = owner;
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            return true;
        }

        @Override
        public Plugin getPlugin() {
            return owner;
        }
    }

    /** Stands in for EssentialsX in a mock server. */
    public static class FakeEssentials extends org.bukkit.plugin.java.JavaPlugin {
    }

    private static Economy economy(String name) {
        return (Economy) Proxy.newProxyInstance(Economy.class.getClassLoader(), new Class<?>[]{Economy.class}, (p, m, a) -> {
            return switch (m.getName()) {
                case "getName" -> name;
                case "isEnabled" -> true;
                case "toString" -> "economy " + name;
                case "hashCode" -> name.hashCode();
                case "equals" -> p == a[0];
                default -> m.getReturnType() == boolean.class ? Boolean.FALSE : null;
            };
        });
    }

    private static final class StubPermission extends Permission {
        private final String name;

        StubPermission(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public boolean hasSuperPermsCompat() {
            return true;
        }

        @Override
        public boolean playerHas(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean playerAdd(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean playerRemove(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean groupHas(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean groupAdd(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean groupRemove(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean playerInGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public boolean playerAddGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public boolean playerRemoveGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public String[] getPlayerGroups(String world, String player) {
            return new String[0];
        }

        @Override
        public String getPrimaryGroup(String world, String player) {
            return null;
        }

        @Override
        public String[] getGroups() {
            return new String[0];
        }

        @Override
        public boolean hasGroupSupport() {
            return false;
        }

        @Override
        public boolean playerHas(String world, OfflinePlayer player, String permission) {
            return false;
        }
    }

    @Test
    void anAliasTakenByAnotherPluginIsReported() {
        // A plugin whose plugin.yml declares /msg with the alias pm, like EssentialsX 2.22.0 does.
        String yaml = "name: Essentials\nversion: 2.22.0\nmain: " + FakeEssentials.class.getName()
                + "\napi-version: '1.13'\ncommands:\n  msg:\n    aliases: [w, pm]\n";
        Plugin essentials = MockBukkit.loadWith(FakeEssentials.class, new java.io.ByteArrayInputStream(yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        server.getCommandMap().register("essentials", new OwnedCommand("msg", List.of("w"), essentials));
        List<Finding> findings = ConflictDetector.detect(server, manager.snapshot());
        Finding pm = findings.stream().filter(f -> f.detail().startsWith("/pm ")).findFirst().orElse(null);
        // NexusCore's take-over (default on) gives /pm to NexusPluginManager, so the alias is shadowed.
        assertTrue(pm != null, findings.toString());
        assertEquals(Finding.Type.COMMAND_SHADOWED, pm.type());
        assertEquals(List.of("Essentials", "NexusPluginManager"), pm.plugins());
        assertTrue(pm.detail().contains("alias of /msg"), pm.detail());
        assertTrue(findings.stream().noneMatch(f -> f.detail().startsWith("/w ")), "/w stays with Essentials");
    }

    @Test
    void aCleanServerHasNoOverlaps() {
        assertTrue(ConflictDetector.detect(server, manager.snapshot()).isEmpty(),
                ConflictDetector.detect(server, manager.snapshot()).toString());
    }

    @Test
    void twoVaultPermissionProvidersAreCompeting() {
        Plugin vault = MockBukkit.createMockPlugin("Vault");
        Plugin luckPerms = MockBukkit.createMockPlugin("LuckPerms");
        Plugin nexusPerms = MockBukkit.createMockPlugin("OtherPerms");
        server.getServicesManager().register(Permission.class, new StubPermission("LuckPerms"), luckPerms, ServicePriority.Highest);
        server.getServicesManager().register(Permission.class, new StubPermission("OtherPerms"), nexusPerms, ServicePriority.Normal);
        List<Finding> findings = ConflictDetector.detect(server, manager.snapshot());
        Finding f = findings.stream().filter(x -> x.type() == Finding.Type.COMPETING_PERMISSIONS).findFirst().orElseThrow();
        assertEquals(List.of("LuckPerms", "OtherPerms"), f.plugins());
        assertTrue(f.advice().contains("LuckPerms is the permission authority"));
        assertTrue(vault.isEnabled());
    }

    @Test
    void vaultBridgesAreNamedByTheirProviderAndTwoEconomiesCompete() {
        Plugin vault = MockBukkit.createMockPlugin("Vault");
        Plugin nexusEconomy = MockBukkit.createMockPlugin("NexusEconomyStub");
        server.getServicesManager().register(Economy.class, economy("Essentials Economy"), vault, ServicePriority.Normal);
        server.getServicesManager().register(Economy.class, economy("NexusEconomy"), nexusEconomy, ServicePriority.High);
        Finding f = ConflictDetector.detect(server, manager.snapshot()).stream()
                .filter(x -> x.type() == Finding.Type.COMPETING_ECONOMY).findFirst().orElseThrow();
        assertEquals(List.of("Essentials Economy", "NexusEconomyStub"), f.plugins());
    }

    @Test
    void oneProviderOfEachKindIsNotAConflict() {
        Plugin vault = MockBukkit.createMockPlugin("Vault");
        Plugin lp = MockBukkit.createMockPlugin("LuckPerms");
        server.getServicesManager().register(Permission.class, new StubPermission("LuckPerms"), lp, ServicePriority.Normal);
        server.getServicesManager().register(Economy.class, economy("Essentials Economy"), vault, ServicePriority.Normal);
        assertFalse(ConflictDetector.detect(server, manager.snapshot()).stream()
                .anyMatch(x -> x.type() != Finding.Type.COMMAND_SHADOWED));
    }

    @Test
    void luckPermsNextToNexusPermissionsIsReportedEvenWithoutVault() {
        MockBukkit.createMockPlugin("LuckPerms");
        MockBukkit.createMockPlugin("NexusPermissions");
        Finding f = ConflictDetector.detect(server, manager.snapshot()).stream()
                .filter(x -> x.type() == Finding.Type.COMPETING_PERMISSIONS).findFirst().orElseThrow();
        assertEquals(List.of("LuckPerms", "NexusPermissions"), f.plugins());
    }

    @Test
    void vaultAdapterReadsTheRealServicesAndMissingProvidersMakeItPartial() {
        MockBukkit.createMockPlugin("Vault");
        Plugin lp = MockBukkit.createMockPlugin("LuckPerms");
        server.getServicesManager().register(Permission.class, new StubPermission("LuckPerms"), lp, ServicePriority.Normal);
        IntegrationStatus status = manager.integrations().evaluate(manager.integrations().find("Vault").orElseThrow(), manager.snapshot());
        assertEquals(SupportLevel.PARTIAL, status.level(), status.checks().toString());
        assertTrue(status.checks().stream().anyMatch(c -> c.feature().equals("a permission provider is in use") && c.passed()
                && c.detail().contains("LuckPerms")));
        assertTrue(status.checks().stream().anyMatch(c -> c.feature().equals("an economy provider is in use") && !c.passed()));
        assertEquals(5, status.checks().size());

        server.getServicesManager().register(Economy.class, economy("Essentials Economy"), lp, ServicePriority.Normal);
        IntegrationStatus both = manager.integrations().evaluate(manager.integrations().find("Vault").orElseThrow(), manager.snapshot());
        assertEquals(SupportLevel.CONNECTED, both.level(), both.checks().toString());
    }

    @Test
    void luckPermsAndPlaceholderApiAdaptersFailSafelyWhenTheirPluginIsNotReallyRunning() {
        // MockBukkit cannot run the real plugins, so these adapters must degrade to a failed check, not an exception.
        MockBukkit.createMockPlugin("LuckPerms");
        MockBukkit.createMockPlugin("PlaceholderAPI");
        for (String id : List.of("LuckPerms", "PlaceholderAPI")) {
            IntegrationStatus status = manager.integrations().evaluate(manager.integrations().find(id).orElseThrow(), manager.snapshot());
            assertTrue(status.hasAdapter(), id);
            assertTrue(status.level() == SupportLevel.DETECTED || status.level() == SupportLevel.PARTIAL, id + " " + status.level());
            assertFalse(status.checks().isEmpty(), id);
            assertTrue(status.checks().stream().anyMatch(c -> !c.passed()), id + " " + status.checks());
        }
    }

    @Test
    void adaptersDeclareTheirRealCheckCounts() {
        // The recorded-test rule depends on checkCount matching what run() produces when everything is reachable.
        assertEquals(5, new dev.nexus.pluginmanager.integration.adapter.VaultAdapter().checkCount());
        assertEquals(4, new dev.nexus.pluginmanager.integration.adapter.LuckPermsAdapter().checkCount());
        assertEquals(3, new dev.nexus.pluginmanager.integration.adapter.PlaceholderApiAdapter().checkCount());
    }
}
