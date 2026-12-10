package dev.nexus.pluginmanager.integration;

import java.util.List;

/**
 * The evaluated state of one known plugin.
 *
 * @param plugin       the inventory entry
 * @param installed    names and versions of the loaded plugins that belong to the entry, as {@code Name version}
 * @param enabled      whether the main plugin is enabled
 * @param level        how far support is proven
 * @param checks       adapter checks of this evaluation (empty when no adapter ran)
 * @param hasAdapter   whether an adapter exists for this plugin
 * @param testedNote   when a recorded test exists, which version it covered, otherwise an empty string
 * @param nexusHook    NexusCore's own hook state ("active", "off", "outdated", "missing") or an empty string
 */
public record IntegrationStatus(KnownPlugin plugin, List<String> installed, boolean enabled, SupportLevel level,
                                List<Check> checks, boolean hasAdapter, String testedNote, String nexusHook) {

    public IntegrationStatus {
        installed = List.copyOf(installed);
        checks = List.copyOf(checks);
    }
}
