package dev.nexus.pluginmanager.integration;

/**
 * One thing an adapter tried against a plugin and what happened.
 *
 * @param feature what was checked, in plain words
 * @param passed  whether it worked
 * @param detail  what was read, or why it failed
 */
public record Check(String feature, boolean passed, String detail) {
}
