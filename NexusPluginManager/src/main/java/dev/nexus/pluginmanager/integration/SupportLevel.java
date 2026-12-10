package dev.nexus.pluginmanager.integration;

/**
 * How far Nexus support for a third-party plugin has been proven on this server. The levels are strictly ordered by
 * evidence; nothing is promoted without it.
 */
public enum SupportLevel {
    /** The plugin is not installed. */
    NOT_INSTALLED,
    /** Installed; name and version were read from the server. Nothing else was checked. */
    DETECTED,
    /** An adapter reached the plugin through its documented API and every one of its checks passed just now. */
    CONNECTED,
    /** An adapter reached the plugin, but at least one of its checks failed. */
    PARTIAL,
    /** Connected, and the same plugin version passed every adapter check in a recorded, executed test run. */
    FULLY_TESTED
}
