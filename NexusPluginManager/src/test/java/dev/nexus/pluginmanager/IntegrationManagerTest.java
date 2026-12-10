package dev.nexus.pluginmanager;

import dev.nexus.pluginmanager.integration.AdapterContext;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.IntegrationAdapter;
import dev.nexus.pluginmanager.integration.IntegrationManager;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.KnownPlugin;
import dev.nexus.pluginmanager.integration.KnownPlugins;
import dev.nexus.pluginmanager.integration.SupportLevel;
import dev.nexus.pluginmanager.integration.VerifiedRegistry;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrationManagerTest {

    private static final KnownPlugin FOO = new KnownPlugin("Foo", List.of("Foo", "FooUnlocked"), List.of(), true, "");

    private static PluginInfo plugin(String name, String version, boolean enabled) {
        return new PluginInfo(name, version, enabled, false, "x." + name, "", "", "", List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), 0);
    }

    private static ServerSnapshot snapshot(PluginInfo... plugins) {
        return new ServerSnapshot(List.of(plugins), List.of(), List.of(), Instant.EPOCH);
    }

    private static IntegrationAdapter adapter(int count, Function<AdapterContext, List<Check>> body) {
        return new IntegrationAdapter() {
            @Override
            public String id() {
                return "Foo";
            }

            @Override
            public int checkCount() {
                return count;
            }

            @Override
            public List<Check> run(AdapterContext context) {
                return body.apply(context);
            }
        };
    }

    private static IntegrationManager manager(IntegrationAdapter adapter, VerifiedRegistry registry) {
        return new IntegrationManager(null, null, List.of(FOO), adapter == null ? List.of() : List.of(adapter), registry);
    }

    private static Check ok(String f) {
        return new Check(f, true, "ok");
    }

    private static Check bad(String f) {
        return new Check(f, false, "no");
    }

    @Test
    void notInstalledAndDetectedLevels() {
        IntegrationManager m = manager(null, new VerifiedRegistry());
        assertEquals(SupportLevel.NOT_INSTALLED, m.evaluate(FOO, snapshot()).level());
        IntegrationStatus detected = m.evaluate(FOO, snapshot(plugin("Foo", "1.0", true)));
        assertEquals(SupportLevel.DETECTED, detected.level());
        assertEquals(List.of("Foo 1.0"), detected.installed());
        assertFalse(detected.hasAdapter());
    }

    @Test
    void aliasNameCountsAsInstalled() {
        IntegrationManager m = manager(null, new VerifiedRegistry());
        assertEquals(List.of("FooUnlocked 2"), m.evaluate(FOO, snapshot(plugin("FooUnlocked", "2", true))).installed());
    }

    @Test
    void disabledPluginIsOnlyDetectedAndTheAdapterDoesNotRun() {
        boolean[] ran = {false};
        IntegrationManager m = manager(adapter(1, c -> {
            ran[0] = true;
            return List.of(ok("a"));
        }), new VerifiedRegistry());
        IntegrationStatus status = m.evaluate(FOO, snapshot(plugin("Foo", "1", false)));
        assertEquals(SupportLevel.DETECTED, status.level());
        assertFalse(status.enabled());
        assertFalse(ran[0]);
    }

    @Test
    void levelFollowsTheChecks() {
        ServerSnapshot s = snapshot(plugin("Foo", "1.0", true));
        assertEquals(SupportLevel.CONNECTED, manager(adapter(2, c -> List.of(ok("a"), ok("b"))), new VerifiedRegistry()).evaluate(FOO, s).level());
        assertEquals(SupportLevel.PARTIAL, manager(adapter(2, c -> List.of(ok("a"), bad("b"))), new VerifiedRegistry()).evaluate(FOO, s).level());
        assertEquals(SupportLevel.DETECTED, manager(adapter(2, c -> List.of(bad("a"), bad("b"))), new VerifiedRegistry()).evaluate(FOO, s).level());
    }

    @Test
    void anAdapterThatThrowsOrCannotLinkIsAFailedCheckNotACrash() {
        ServerSnapshot s = snapshot(plugin("Foo", "1.0", true));
        IntegrationStatus thrown = manager(adapter(1, c -> {
            throw new IllegalStateException("boom");
        }), new VerifiedRegistry()).evaluate(FOO, s);
        assertEquals(SupportLevel.DETECTED, thrown.level());
        assertTrue(thrown.checks().get(0).detail().contains("boom"));
        IntegrationStatus linkage = manager(adapter(1, c -> {
            throw new NoClassDefFoundError("some/Missing");
        }), new VerifiedRegistry()).evaluate(FOO, s);
        assertEquals(SupportLevel.DETECTED, linkage.level());
        assertTrue(linkage.checks().get(0).detail().contains("NoClassDefFoundError"));
    }

    @Test
    void fullyTestedNeedsARecordForTheExactVersionWithNoFailuresAndAllChecks() {
        ServerSnapshot s = snapshot(plugin("Foo", "1.0", true));
        IntegrationAdapter two = adapter(2, c -> List.of(ok("a"), ok("b")));
        VerifiedRegistry registry = new VerifiedRegistry();
        registry.add("Foo", new VerifiedRegistry.Record("1.0", "Paper test", "2026-12-06", 2, 0));
        IntegrationStatus full = manager(two, registry).evaluate(FOO, s);
        assertEquals(SupportLevel.FULLY_TESTED, full.level());
        assertTrue(full.testedNote().contains("2026-12-06") && full.testedNote().contains("Paper test"));

        // A different installed version is only Connected, with a note saying what was tested.
        IntegrationStatus other = manager(two, registry).evaluate(FOO, snapshot(plugin("Foo", "1.1", true)));
        assertEquals(SupportLevel.CONNECTED, other.level());
        assertTrue(other.testedNote().contains("tested on 1.0") && other.testedNote().contains("you run 1.1"), other.testedNote());

        // A record that covered fewer checks than the adapter makes today no longer counts.
        IntegrationAdapter three = adapter(3, c -> List.of(ok("a"), ok("b"), ok("c")));
        assertEquals(SupportLevel.CONNECTED, manager(three, registry).evaluate(FOO, s).level());

        // A record with failures never counts.
        VerifiedRegistry failing = new VerifiedRegistry();
        failing.add("Foo", new VerifiedRegistry.Record("1.0", "Paper test", "2026-12-06", 1, 1));
        assertEquals(SupportLevel.CONNECTED, manager(two, failing).evaluate(FOO, s).level());

        // Even a matching record cannot lift a plugin whose checks fail now.
        assertEquals(SupportLevel.PARTIAL, manager(adapter(2, c -> List.of(ok("a"), bad("b"))), registry).evaluate(FOO, s).level());
    }

    @Test
    void registryParsesTheFileFormatAndSurvivesGarbage() {
        String yaml = """
                verified:
                  Foo:
                    - plugin-version: "1.0"
                      server: "Paper 26.3 build 273"
                      date: "2026-12-06"
                      checks-passed: 3
                      checks-failed: 0
                """;
        VerifiedRegistry registry = VerifiedRegistry.load(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
        assertTrue(registry.proof("Foo", "1.0", 3).isPresent());
        assertTrue(registry.proof("foo", "1.0", 3).isPresent(), "ids are case-insensitive");
        assertTrue(registry.proof("Foo", "1.0", 4).isEmpty());
        assertTrue(VerifiedRegistry.load(null).proof("Foo", "1.0", 1).isEmpty());
        assertTrue(VerifiedRegistry.load(new ByteArrayInputStream("verified: [not, a, map".getBytes(StandardCharsets.UTF_8)))
                .proof("Foo", "1.0", 1).isEmpty());
    }

    @Test
    void shippedFilesAreConsistent() {
        List<KnownPlugin> known = KnownPlugins.load(getClass().getResourceAsStream("/known-plugins.yml"));
        assertTrue(known.size() >= 20, "inventory is loaded: " + known.size());
        KnownPlugin essentials = known.stream().filter(k -> k.id().equals("EssentialsX")).findFirst().orElseThrow();
        assertEquals(List.of("Essentials"), essentials.pluginNames());
        assertEquals(List.of("Essentials"), essentials.namePrefixes());
        KnownPlugin coreProtect = known.stream().filter(k -> k.id().equals("CoreProtect")).findFirst().orElseThrow();
        assertTrue(coreProtect.nameVerified() && coreProtect.pluginNames().contains("CoreProtect"));
        assertFalse(known.stream().filter(k -> k.id().equals("Vault")).findFirst().orElseThrow().nameVerified());
        assertEquals(known.size(), known.stream().map(KnownPlugin::id).distinct().count(), "ids are unique");
        // No test run has been recorded yet, so the shipped registry must not claim anything.
        VerifiedRegistry shipped = VerifiedRegistry.load(getClass().getResourceAsStream("/verified-integrations.yml"));
        for (KnownPlugin k : known) {
            assertTrue(shipped.testedVersions(k.id()).isEmpty(), k.id());
        }
    }

    @Test
    void modulePrefixMatchesEssentialsAddOns() {
        List<KnownPlugin> known = KnownPlugins.load(getClass().getResourceAsStream("/known-plugins.yml"));
        IntegrationManager m = new IntegrationManager(null, null, known, List.of(), new VerifiedRegistry());
        IntegrationStatus status = m.evaluate(m.find("EssentialsX").orElseThrow(),
                snapshot(plugin("Essentials", "2.22.0", true), plugin("EssentialsChat", "2.22.0", true),
                        plugin("EssentialsSpawn", "2.22.0", true), plugin("Other", "1", true)));
        assertEquals(3, status.installed().size());
        assertEquals(SupportLevel.DETECTED, status.level());
    }
}
