package dev.nexus.pluginmanager.updates;

/**
 * The outcome of checking one plugin.
 *
 * @param plugin     plugin name as the server reports it
 * @param installed  installed version string
 * @param latest     newest release version string found, or an empty string
 * @param status     the verdict
 * @param source     where it was looked up, or an empty string
 * @param checkedAt  epoch milliseconds
 * @param detail     error text or a short note
 * @param url        page of the newest release, or an empty string
 */
public record UpdateResult(String plugin, String installed, String latest, Status status, String source, long checkedAt,
                           String detail, String url) {

    public enum Status {
        /** The newest release has the same version number as the installed one (or an older one). */
        UP_TO_DATE,
        /** A release with a higher version number exists. */
        UPDATE_AVAILABLE,
        /** The two version strings could not be compared. */
        UNCOMPARABLE,
        /** No update source is known for this plugin. */
        NO_SOURCE,
        /** The lookup failed. */
        ERROR
    }
}
