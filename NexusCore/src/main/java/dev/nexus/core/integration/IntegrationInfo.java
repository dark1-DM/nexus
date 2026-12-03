package dev.nexus.core.integration;

/**
 * The state of one known third-party plugin.
 *
 * @param name       display name, e.g. "WorldGuard"
 * @param pluginName the plugin actually found (may differ, e.g. VaultUnlocked for Vault), or the expected name
 * @param version    detected version, empty when missing
 * @param minVersion lowest version Nexus hooks into, empty for any
 * @param mode       configured mode: auto, true (expected) or false (off)
 * @param state      result of detection
 * @param purpose    what Nexus uses it for
 */
public record IntegrationInfo(String name, String pluginName, String version, String minVersion, String mode,
                              State state, String purpose) {

    public enum State {
        /** Installed, enabled, new enough and allowed: hooks are on. */
        ACTIVE,
        /** Installed but switched off in integrations.yml. */
        DISABLED,
        /** Installed but older than {@code minVersion}: hooks stay off. */
        OUTDATED,
        /** Not installed (or failed to enable). */
        MISSING
    }

    public boolean active() {
        return state == State.ACTIVE;
    }
}
