package dev.nexus.pluginmanager;

import dev.nexus.pluginmanager.DependencyIssue.Type;
import dev.nexus.pluginmanager.scan.DependencyAnalyzer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DependencyAnalyzerTest {

    private static PluginInfo plugin(String name, boolean enabled, List<String> hard, List<String> soft, List<String> provides) {
        return new PluginInfo(name, "1.0", enabled, false, "x." + name, "", "", "", List.of(), hard, soft, List.of(),
                provides, List.of(), List.of(), 0);
    }

    private static ServerSnapshot snapshot(List<PluginInfo> plugins, List<JarDescriptor> jars) {
        return new ServerSnapshot(plugins, jars, List.of(), Instant.EPOCH);
    }

    private static List<DependencyIssue> of(List<DependencyIssue> all, Type type) {
        return all.stream().filter(i -> i.type() == type).toList();
    }

    @Test
    void cleanServerHasNoProblems() {
        ServerSnapshot s = snapshot(List.of(plugin("A", true, List.of(), List.of(), List.of()),
                plugin("B", true, List.of("A"), List.of(), List.of())), List.of());
        assertTrue(DependencyAnalyzer.analyze(s).isEmpty());
    }

    @Test
    void missingAndDisabledRequirements() {
        ServerSnapshot s = snapshot(List.of(
                plugin("A", false, List.of(), List.of(), List.of()),
                plugin("B", true, List.of("A", "Ghost"), List.of(), List.of())), List.of());
        List<DependencyIssue> all = DependencyAnalyzer.analyze(s);
        assertEquals("A", of(all, Type.PLUGIN_DISABLED).get(0).plugin());
        DependencyIssue disabled = of(all, Type.DISABLED_REQUIRED).get(0);
        assertEquals("B", disabled.plugin());
        assertEquals("A", disabled.other());
        DependencyIssue missing = of(all, Type.MISSING_REQUIRED).get(0);
        assertEquals("B", missing.plugin());
        assertEquals("Ghost", missing.other());
    }

    @Test
    void providedNameSatisfiesDependencyCaseInsensitively() {
        ServerSnapshot s = snapshot(List.of(
                plugin("VaultUnlocked", true, List.of(), List.of(), List.of("Vault")),
                plugin("Shop", true, List.of("vault"), List.of(), List.of())), List.of());
        assertTrue(DependencyAnalyzer.analyze(s).isEmpty());
        assertEquals(List.of("Shop"), DependencyAnalyzer.requiredBy(s, "Vault", true));
    }

    @Test
    void missingSoftDependencyIsANoteNotAProblem() {
        ServerSnapshot s = snapshot(List.of(plugin("A", true, List.of(), List.of("Optional"), List.of())), List.of());
        List<DependencyIssue> all = DependencyAnalyzer.analyze(s);
        assertEquals(1, all.size());
        assertEquals(Type.SOFT_MISSING, all.get(0).type());
        assertTrue(!all.get(0).type().problem());
    }

    @Test
    void jarThatWasNotLoadedIsReportedWithItsMissingRequirements() {
        ServerSnapshot s = snapshot(List.of(plugin("A", true, List.of(), List.of(), List.of())),
                List.of(new JarDescriptor("a.jar", "A", "1", "plugin.yml", List.of()),
                        new JarDescriptor("b.jar", "B", "2", "plugin.yml", List.of("A", "Nope"))));
        List<DependencyIssue> all = DependencyAnalyzer.analyze(s);
        List<DependencyIssue> notLoaded = of(all, Type.JAR_NOT_LOADED);
        assertEquals(1, notLoaded.size());
        assertEquals("B", notLoaded.get(0).plugin());
        assertEquals("Nope", notLoaded.get(0).other());
        assertTrue(notLoaded.get(0).detail().contains("b.jar") && notLoaded.get(0).detail().contains("Nope"));
    }

    @Test
    void circularRequirementsAreReportedOnce() {
        ServerSnapshot s = snapshot(List.of(
                plugin("A", true, List.of("B"), List.of(), List.of()),
                plugin("B", true, List.of("C"), List.of(), List.of()),
                plugin("C", true, List.of("A"), List.of(), List.of()),
                plugin("D", true, List.of("A"), List.of(), List.of())), List.of());
        List<DependencyIssue> cycles = of(DependencyAnalyzer.analyze(s), Type.CYCLE);
        assertEquals(1, cycles.size(), cycles.toString());
        assertTrue(cycles.get(0).other().contains("A") && cycles.get(0).other().contains("B")
                && cycles.get(0).other().contains("C") && !cycles.get(0).other().contains("D"));
    }

    @Test
    void requiredByDistinguishesHardFromSoft() {
        ServerSnapshot s = snapshot(List.of(
                plugin("Core", true, List.of(), List.of(), List.of()),
                plugin("Hard", true, List.of("Core"), List.of(), List.of()),
                plugin("Soft", true, List.of(), List.of("Core"), List.of())), List.of());
        assertEquals(List.of("Hard"), DependencyAnalyzer.requiredBy(s, "Core", true));
        assertEquals(List.of("Soft"), DependencyAnalyzer.requiredBy(s, "Core", false));
    }
}
