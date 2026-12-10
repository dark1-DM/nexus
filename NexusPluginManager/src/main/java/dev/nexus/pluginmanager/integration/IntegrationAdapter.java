package dev.nexus.pluginmanager.integration;

import java.util.List;

/**
 * Checks one third-party plugin through its documented API only. An adapter must never change anything in the plugin,
 * reload it, or reach into its internals. Adapters run on the main thread and are expected to be fast.
 * <p>
 * Implementations that use a plugin's classes must only touch them from {@link #run}, which the manager calls only
 * when the plugin is installed and enabled, and a missing class is reported as a failed check.
 */
public interface IntegrationAdapter {

    /** Identifier shared with {@code known-plugins.yml} and {@code verified-integrations.yml}. */
    String id();

    /** Number of checks {@link #run} makes when everything is reachable; a recorded test only counts for this many. */
    int checkCount();

    /** Runs the checks. A thrown exception or linkage error is turned into a failed check by the caller. */
    List<Check> run(AdapterContext context);
}
