package dev.nexus.pluginmanager.gui;

import dev.nexus.pluginmanager.DependencyIssue;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.ServerSnapshot;
import dev.nexus.pluginmanager.integration.Finding;
import dev.nexus.pluginmanager.integration.IntegrationStatus;

import java.util.List;

/**
 * Everything the read-only menus show, collected once so that opening several menus in a row does not rescan the
 * server. Built by {@link PmGui#loadData}; the jar files are read off the main thread.
 *
 * @param snapshot     loaded plugins and plugin jars
 * @param issues       dependency problems and notes
 * @param integrations evaluated support level of every known plugin
 * @param findings     overlaps (shadowed commands, competing permission or economy systems)
 * @param builtAt      epoch milliseconds
 */
public record GuiData(ServerSnapshot snapshot, List<DependencyIssue> issues, List<IntegrationStatus> integrations,
                      List<Finding> findings, long builtAt) {

    public GuiData {
        issues = List.copyOf(issues);
        integrations = List.copyOf(integrations);
        findings = List.copyOf(findings);
    }

    /** Problems (not notes) that concern the plugin, either as the plugin itself or as the other side. */
    public List<DependencyIssue> problemsOf(String plugin) {
        return issues.stream().filter(i -> i.type().problem()).filter(i -> involves(i, plugin)).toList();
    }

    public List<DependencyIssue> issuesOf(String plugin) {
        return issues.stream().filter(i -> involves(i, plugin)).toList();
    }

    public long problemCount() {
        return issues.stream().filter(i -> i.type().problem()).count();
    }

    public long noteCount() {
        return issues.stream().filter(i -> !i.type().problem()).count();
    }

    public java.util.Optional<IntegrationStatus> integrationOf(String pluginName) {
        return integrations.stream().filter(s -> s.plugin().pluginNames().stream().anyMatch(n -> n.equalsIgnoreCase(pluginName))
                || s.plugin().namePrefixes().stream().anyMatch(pre -> pluginName.toLowerCase(java.util.Locale.ROOT)
                .startsWith(pre.toLowerCase(java.util.Locale.ROOT)))).findFirst();
    }

    public java.util.Optional<PluginInfo> plugin(String name) {
        return snapshot.exact(name);
    }

    private static boolean involves(DependencyIssue i, String plugin) {
        return i.plugin().equalsIgnoreCase(plugin) || i.other().equalsIgnoreCase(plugin);
    }
}
