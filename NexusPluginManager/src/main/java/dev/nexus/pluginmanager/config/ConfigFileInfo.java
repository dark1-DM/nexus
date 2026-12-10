package dev.nexus.pluginmanager.config;

/**
 * A configuration-like file in a plugin's data folder.
 *
 * @param path     path relative to the data folder, with {@code /} separators
 * @param size     size in bytes
 * @param modified last modified time, epoch milliseconds
 */
public record ConfigFileInfo(String path, long size, long modified) {
}
