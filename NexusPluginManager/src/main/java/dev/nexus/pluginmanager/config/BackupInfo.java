package dev.nexus.pluginmanager.config;

/**
 * One configuration backup (a zip file in the manager's backups folder).
 *
 * @param id            file name without {@code .zip}; this is what commands take
 * @param plugin        plugin the files came from
 * @param pluginVersion plugin version at the time
 * @param created       epoch milliseconds
 * @param note          free text given at creation, may be empty
 * @param fileCount     configuration files inside
 * @param zipBytes      size of the zip file
 */
public record BackupInfo(String id, String plugin, String pluginVersion, long created, String note, int fileCount, long zipBytes) {
}
