package dev.nexus.pluginmanager.integration;

import java.util.List;

/**
 * Something worth the server owner's attention that was found by comparing plugins, not a failure of one plugin.
 *
 * @param type     kind of finding
 * @param plugins  the plugins involved
 * @param detail   plain-English description
 * @param advice   what to consider doing, or an empty string
 */
public record Finding(Type type, List<String> plugins, String detail, String advice) {

    public enum Type {
        /** A command label belongs to one plugin's own list but another plugin answers it. */
        COMMAND_SHADOWED,
        /** More than one permission system is active. */
        COMPETING_PERMISSIONS,
        /** More than one economy is active. */
        COMPETING_ECONOMY
    }

    public Finding {
        plugins = List.copyOf(plugins);
    }
}
