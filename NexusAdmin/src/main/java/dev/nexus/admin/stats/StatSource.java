package dev.nexus.admin.stats;

import java.util.Map;

/** Adds one plugin's server statistics to the dashboard. Implementations are only loaded when that plugin runs. */
public interface StatSource {

    /** Called on the main thread; must be quick (counts of what the plugin already has in memory). */
    void collect(Map<String, String> out);
}
